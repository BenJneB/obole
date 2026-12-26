"""Client de l'API Numista v3 avec cache SQLite et compteur de quota.

Référence : swagger officiel v3.36.4 (https://en.numista.com/api/doc/index.php).
- Clé dans l'en-tête "Numista-API-Key".
- Plan gratuit : 2 000 requêtes / mois. L'endpoint /search_by_image est payant : jamais utilisé ici.
- Toute réponse du catalogue est mise en cache (table numista_cache, 90 jours ; 2 ans pour les
  millésimes d'un type qui n'est plus frappé) ; chaque requête
  réellement envoyée est comptée (table api_usage, par mois).
- Sert à construire le catalogue euro (scripts/build_euro_catalog.py) ; la synchro de ma collection
  se fait depuis l'appli Android.
"""

import asyncio
import json
from collections.abc import Callable
from datetime import UTC, datetime, timedelta

import httpx
from sqlalchemy import Engine
from sqlmodel import Session

from ..db import cache_key
from ..models import ApiUsage, NumistaCache, utcnow

CACHE_TTL = timedelta(days=90)  # le catalogue change peu
QUOTA_SAFETY_MARGIN = 20  # requêtes gardées en réserve
ENDED_CACHE_TTL = timedelta(days=730)  # millésimes d'un type terminé : seules des corrections sont possibles
ENDED_AFTER_YEARS = 2  # terminé = aucun millésime l'année de la lecture ni la précédente (saisie tardive)
# Durée de validité d'une réponse en cache, d'après son contenu et sa date de lecture
TtlRule = Callable[[dict | list, datetime], timedelta]
OBJECT_TYPE_COINS = 147  # d'après la doc : "the ID 147 can be used to search for coins only"


class NumistaError(RuntimeError):
    pass


class QuotaError(NumistaError):
    pass


class NumistaNotFound(NumistaError):
    pass


class RequestLimitReached(NumistaError):
    """Plafond de requêtes réseau fixé pour ce client atteint (le cache reste utilisable)."""


class NumistaClient:
    def __init__(
        self,
        api_key: str,
        base_url: str,
        engine: Engine,
        monthly_quota: int = 2000,
        transport: httpx.AsyncBaseTransport | None = None,  # injecté par les tests
        max_network_requests: int | None = None,  # plafond pour ce client ; None = quota du mois seulement
    ):
        self._api_key = api_key
        self.base_url = base_url.rstrip("/")
        self.engine = engine
        self.monthly_quota = monthly_quota
        self._transport = transport
        self.network_requests = 0  # requêtes réellement envoyées par ce client
        self.max_network_requests = max_network_requests

    @property
    def configured(self) -> bool:
        return bool(self._api_key)

    # --- quota -----------------------------------------------------------------
    @staticmethod
    def _month() -> str:
        return datetime.now(UTC).strftime("%Y-%m")

    def used_this_month(self) -> int:
        with Session(self.engine) as session:
            usage = session.get(ApiUsage, self._month())
            return usage.numista_requests if usage else 0

    def remaining(self) -> int:
        return max(0, self.monthly_quota - QUOTA_SAFETY_MARGIN - self.used_this_month())

    def _count_request(self) -> None:
        with self.engine.begin() as conn:
            conn.exec_driver_sql(
                "INSERT INTO api_usage (month, numista_requests) VALUES (?, 1) "
                "ON CONFLICT(month) DO UPDATE SET numista_requests = numista_requests + 1",
                (self._month(),),
            )
        self.network_requests += 1

    # --- cache -----------------------------------------------------------------
    def _cache_get(self, key: str, ttl: TtlRule | None = None) -> dict | list | None:
        with Session(self.engine) as session:
            row = session.get(NumistaCache, key)
            if row:
                data = json.loads(row.response_json)
                if utcnow() - row.fetched_at < (ttl(data, row.fetched_at) if ttl else CACHE_TTL):
                    return data
        return None

    def _cache_put(self, key: str, data: dict | list) -> None:
        with Session(self.engine) as session:
            session.merge(NumistaCache(key=key, response_json=json.dumps(data, ensure_ascii=False)))
            session.commit()

    # --- requêtes ----------------------------------------------------------------
    async def _send(self, method: str, path: str, *, params: dict | None = None) -> httpx.Response:
        """Envoie une requête (comptée dans le quota) ; gère 429, erreurs réseau et codes d'erreur.
        Renvoie la réponse en cas de succès (2xx)."""
        if self.max_network_requests is not None and self.network_requests >= self.max_network_requests:
            raise RequestLimitReached(f"plafond de {self.max_network_requests} requêtes atteint")
        if not self.configured:
            raise NumistaError("NUMISTA_API_KEY absente du fichier .env")
        if self.remaining() <= 0:
            raise QuotaError(
                f"Quota Numista presque atteint ({self.used_this_month()}/{self.monthly_quota} ce mois-ci)."
            )
        headers = {"Numista-API-Key": self._api_key}
        try:
            async with httpx.AsyncClient(timeout=30, transport=self._transport) as client:
                for attempt in range(2):
                    self._count_request()
                    response = await client.request(
                        method, f"{self.base_url}{path}", params=params, headers=headers
                    )
                    if response.status_code != 429:
                        break
                    # 429 = trop de requêtes simultanées OU quota mensuel atteint
                    retry_after = response.headers.get("Retry-After", "")
                    wait = int(retry_after) if retry_after.isdigit() else 5
                    if attempt == 1 or wait > 60:
                        raise QuotaError(f"Numista : HTTP 429 ({_error_message(response)})")
                    await asyncio.sleep(wait)
        except httpx.HTTPError as exc:
            raise NumistaError(f"Numista injoignable : {exc}") from exc

        if response.status_code == 401:
            raise NumistaError("Numista : clé API invalide ou absente (HTTP 401)")
        if response.status_code == 403:
            raise NumistaError(f"Numista : accès refusé (HTTP 403, {_error_message(response)})")
        if response.status_code == 404:
            raise NumistaNotFound(f"Numista : introuvable ({path})")
        if not 200 <= response.status_code < 300:
            raise NumistaError(f"Numista : HTTP {response.status_code} ({_error_message(response)})")
        return response

    @staticmethod
    def _json(response: httpx.Response, expected: type = dict):
        """Corps JSON de la réponse, du type attendu (objet, ou liste pour /types/{id}/issues)."""
        try:
            data = response.json()
        except ValueError as exc:
            raise NumistaError(f"Numista : réponse illisible ({response.text[:200]})") from exc
        if not isinstance(data, expected):
            raise NumistaError(f"Numista : réponse inattendue ({response.text[:200]})")
        return data

    async def get(
        self, path: str, params: dict | None = None, expected: type = dict, ttl: TtlRule | None = None
    ):
        """GET du catalogue, avec cache (90 jours, ou selon `ttl`). `expected` : dict, ou list pour une
        réponse en liste."""
        params = {k: v for k, v in (params or {}).items() if v is not None}
        key = cache_key(path, params)
        cached = self._cache_get(key, ttl)
        if isinstance(cached, expected):
            return cached
        data = self._json(await self._send("GET", path, params=params), expected)
        self._cache_put(key, data)
        return data

    # --- endpoints utilisés --------------------------------------------------------
    async def search_types(
        self,
        q: str | None = None,
        *,
        issuer: str | None = None,
        object_type: int | None = None,
        date: str | None = None,
        lang: str = "en",
        count: int = 5,
        page: int | None = None,
    ) -> dict:
        """GET /types. `date` = année grégorienne (ou plage "1800-1850")."""
        params = {
            "q": q, "issuer": issuer, "object_type": object_type, "date": date,
            "lang": lang, "count": count, "order": "relevance" if q else None, "page": page,
        }
        return await self.get("/types", params)

    async def get_type(self, type_id: int, lang: str = "en") -> dict:
        return await self.get(f"/types/{type_id}", {"lang": lang})

    async def type_issues(self, type_id: int, lang: str = "en", max_year: int | None = None) -> list[dict]:
        """GET /types/{id}/issues : millésimes d'un type (année, marques d'atelier, tirage...), en liste.
        `max_year` : dernière année du type d'après la recherche ; plus récente que les millésimes en cache,
        elle les fait relire (frappe reprise après une interruption)."""
        return await self.get(
            f"/types/{type_id}/issues", {"lang": lang}, expected=list,
            ttl=lambda issues, fetched_at: _issues_ttl(issues, fetched_at, max_year),
        )


def _issues_ttl(issues: dict | list, fetched_at: datetime, max_year: int | None) -> timedelta:
    if not isinstance(issues, list):
        return CACHE_TTL
    years = [y for i in issues if (y := i.get("gregorian_year") or i.get("year"))]
    last = max(years, default=None)
    if last is None or last > fetched_at.year - ENDED_AFTER_YEARS or (max_year or 0) > last:
        return CACHE_TTL
    return ENDED_CACHE_TTL


def _error_message(response: httpx.Response) -> str:
    try:
        return response.json().get("error_message", response.text[:200])
    except ValueError:
        return response.text[:200]

