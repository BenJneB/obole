"""Fixtures communes : Numista simulé (httpx.MockTransport), base dans un dossier temporaire.
Aucun test n'utilise le réseau ni le fichier .env du poste."""

from collections.abc import Callable
from pathlib import Path

import httpx
import pytest

from app.db import init_db, make_engine
from app.services.numista import NumistaClient

NUMISTA_URL = "https://numista.test/v3"


def numista_type(type_id: int, title: str = "2 Euro (Arbre)") -> dict:
    return {
        "id": type_id,
        "title": title,
        "object_type": {"id": 147, "name": "Coins"},
        "issuer": {"code": "france", "name": "France"},
        "min_year": 2001,
        "max_year": 2024,
        "obverse_thumbnail": f"https://numista.test/{type_id}-a.jpg",
        "reverse_thumbnail": f"https://numista.test/{type_id}-r.jpg",
    }


class FakeNumista:
    """Numista simulé. `types_handler(params)` décide de la réponse de GET /types."""

    def __init__(self):
        self.requests: list[httpx.Request] = []
        self.fail_with: int | None = None  # code HTTP à renvoyer pour toute requête
        self.types_handler: Callable[[dict], dict] = lambda params: {
            "count": 2, "types": [numista_type(1001), numista_type(1002, "2 Euro (Marianne)")]
        }

    def handler(self, request: httpx.Request) -> httpx.Response:
        self.requests.append(request)
        assert request.headers["Numista-API-Key"] == "test-key"
        if self.fail_with:
            return httpx.Response(self.fail_with, json={"error_message": "simulé"})
        path = request.url.path.removeprefix("/v3")
        params = dict(request.url.params)
        if path == "/types":
            return httpx.Response(200, json=self.types_handler(params))
        if path.startswith("/types/") and path.endswith("/issues"):
            # Millésimes : l'API renvoie une LISTE JSON (pas un objet)
            type_id = int(path.split("/")[2])
            return httpx.Response(200, json=[
                {"id": type_id * 10 + i, "year": 2002, "gregorian_year": 2002, "mint_letter": m}
                for i, m in enumerate("AD")
            ])
        if path.startswith("/types/"):
            type_id = int(path.split("/")[2])
            if type_id == 404:
                return httpx.Response(404, json={"error_message": "Type not found"})
            detail = {**numista_type(type_id), "composition": {"text": "Bimétallique"}}
            return httpx.Response(200, json=detail)
        return httpx.Response(404, json={"error_message": "route inconnue"})

    def paths(self) -> list[str]:
        return [r.url.path.removeprefix("/v3") for r in self.requests]

    @property
    def transport(self) -> httpx.MockTransport:
        return httpx.MockTransport(self.handler)


@pytest.fixture
def data_dir(tmp_path: Path) -> Path:
    return tmp_path / "data"


@pytest.fixture
def fake_numista() -> FakeNumista:
    return FakeNumista()


@pytest.fixture
def engine(data_dir: Path):
    engine = make_engine(data_dir)
    init_db(engine, data_dir)
    yield engine
    engine.dispose()


@pytest.fixture
def numista_client(engine, fake_numista: FakeNumista) -> NumistaClient:
    return NumistaClient("test-key", NUMISTA_URL, engine, 2000, transport=fake_numista.transport)
