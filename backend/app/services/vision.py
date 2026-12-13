"""Client du modèle vision local (Ollama) : préparation des images, prompt et sortie structurée."""

import asyncio
import base64
import io
import json
import re
import time
import unicodedata
from dataclasses import dataclass
from pathlib import Path

import httpx
from PIL import Image, ImageOps

from . import crop

MAX_SIDE = 768  # côté long envoyé au modèle (px) : ~900 tokens par image, tient en VRAM avec num_ctx 4096
# Longueur maximale de la réponse (tokens). Une réponse normale en fait 150 à 300 ; sans limite, un
# modèle qui recopie des inscriptions en boucle peut remplir le contexte et renvoyer un JSON tronqué.
MAX_OUTPUT_TOKENS = 768
MAX_INSCRIPTIONS = 12
MAX_KEYWORDS = 5

# Schéma JSON imposé à la réponse du modèle (paramètre "format" d'Ollama).
EXTRACTION_SCHEMA: dict = {
    "type": "object",
    "properties": {
        "object_type": {"type": "string", "enum": ["coin", "banknote", "token", "unknown"]},
        "country": {"type": ["string", "null"]},
        "country_confidence": {"type": "number"},
        "currency": {"type": ["string", "null"]},
        "denomination_value": {"type": ["number", "null"]},
        "denomination_text": {"type": ["string", "null"]},
        "year": {"type": ["integer", "null"]},
        "year_visible": {"type": "boolean"},
        "inscriptions": {"type": "array", "items": {"type": "string"}, "maxItems": MAX_INSCRIPTIONS},
        "language_of_inscriptions": {"type": ["string", "null"]},
        "description": {"type": "string"},
        "is_commemorative_guess": {"type": "boolean"},
        "search_keywords": {"type": "array", "items": {"type": "string"}, "maxItems": MAX_KEYWORDS},
    },
    "required": [
        "object_type", "country", "country_confidence", "currency", "denomination_value",
        "denomination_text", "year", "year_visible", "inscriptions", "language_of_inscriptions",
        "description", "is_commemorative_guess", "search_keywords",
    ],
}

# Marques nationales sans ambiguïté : si le modèle les transcrit, elles priment sur son « country ».
# Constat sur de vraies photos : gemma4:e4b lit « RF » sur une 2 euro française mais répond
# « Germany » ou « Russia », même quand le prompt explique la marque. Comparaison en majuscules
# sans accents, sur des mots entiers.
COUNTRY_MARKS: list[tuple[str, str]] = [
    (r"RF|REPUBLIQUE FRANCAISE", "France"),
    (r"HELVETIA|CONFOEDERATIO HELVETICA", "Switzerland"),
    (r"DEUTSCHLAND|DEUTSCHES REICH", "Germany"),
    (r"BELGIQUE|BELGIE|BELGIEN", "Belgium"),
    (r"ESPANA", "Spain"),
    (r"REPUBBLICA ITALIANA", "Italy"),
    (r"NEDERLAND|NEDERLANDEN", "Netherlands"),
    (r"EIRE", "Ireland"),
    (r"SUOMI", "Finland"),
    (r"OSTERREICH", "Austria"),
    (r"REPUBLICA PORTUGUESA", "Portugal"),
    (r"CITTA DEL VATICANO", "Vatican City"),
    (r"UNITED STATES OF AMERICA", "United States"),
]


def _plain(text: str) -> str:
    decomposed = unicodedata.normalize("NFKD", text.upper())
    return "".join(c for c in decomposed if not unicodedata.combining(c))


def apply_country_marks(extraction: dict) -> dict:
    """Corrige le pays d'après une marque nationale transcrite dans les inscriptions.

    Seul l'alphabet latin est reconnu (le « РФ » cyrillique de la Russie n'est pas « RF »).
    Les mots-clés qui reprenaient le pays erroné sont retirés : ils fausseraient la recherche.
    """
    text = " | ".join(_plain(i) for i in extraction.get("inscriptions") or [] if isinstance(i, str))
    for pattern, country in COUNTRY_MARKS:
        if not re.search(rf"(?<![A-Z]){pattern}(?![A-Z])", text):
            continue
        wrong = (extraction.get("country") or "").strip().lower()
        if wrong != country.lower():
            extraction["country"] = country
            extraction["country_confidence"] = 1.0
            extraction["search_keywords"] = [
                k for k in extraction.get("search_keywords") or []
                if not isinstance(k, str) or k.strip().lower() not in (wrong, "rf")
            ]
        break
    return extraction


# Prompt en anglais : les modèles open source suivent mieux les consignes en anglais.
PROMPT = """You are a numismatic expert. The image(s) show ONE coin, banknote or token.
{sides}
Extract only what is actually visible. Rules:
- Never invent anything. If a piece of information is not readable, use null.
- "inscriptions": transcribe every readable inscription exactly as written (original script, \
original spelling, keep accents and non-Latin characters). At most {max_inscriptions} entries, \
each one only once: do not repeat the same text.
- "country": the issuing country or state in English, using its historical name if it no longer \
exists (e.g. "Soviet Union", "Roman Empire"). Deduce it from the inscriptions, language and symbols.
- "country_confidence": between 0 and 1.
- "currency": currency name in English, singular (e.g. "euro", "franc", "yen", "kopeck", "dollar", \
"rupee", "denarius").
- "denomination_text": face value in English as a catalogue would write it (e.g. "2 Euro", \
"20 Kopecks", "100 Yen", "1 Dollar", "500 Rupees").
- "year": the Gregorian year of issue if a date is visible (convert other calendars, e.g. \
Japanese era Showa 42 = 1967), otherwise null. "year_visible": true only if a date is printed.
- "search_keywords": 2 to 5 short English keywords useful to search a coin catalogue \
(denomination, country, ruler or main design). For a commemorative issue, include the subject \
being commemorated (e.g. "Nebra", "Olympic Games", "Mozart").
- "description": one short sentence describing the design, in French.
Answer with the JSON object only."""

SIDES_TWO = "The first image is the obverse, the second image is the reverse of the same object."
SIDES_ONE = "Only one image is provided (it may show one side, or both sides next to each other)."


def load_image(path: Path, max_side: int = MAX_SIDE, auto_crop: bool = False) -> Image.Image:
    """Ouvre une photo redressée (EXIF), en RGB sur fond blanc, réduite à `max_side` px.
    `auto_crop` : recadrée sur l'objet avant la réduction (voir crop.py)."""
    with Image.open(path) as img:
        # Réduire d'abord : thumbnail() ne décode qu'une fraction du JPEG (draft), alors que
        # exif_transpose() forcerait le décodage complet. Avec recadrage, on garde 3x plus de
        # pixels pour que l'objet recadré conserve sa netteté.
        img.thumbnail((max_side * 3, max_side * 3) if auto_crop else (max_side, max_side))
        img = ImageOps.exif_transpose(img)
        if img.mode in ("RGBA", "LA", "P"):
            img = img.convert("RGBA")
            background = Image.new("RGB", img.size, (255, 255, 255))
            background.paste(img, mask=img.getchannel("A"))
            img = background
        img = img.convert("RGB")
    if auto_crop:
        img = crop.autocrop(img)
    img.thumbnail((max_side, max_side))
    return img


def encode_jpeg(img: Image.Image) -> str:
    buffer = io.BytesIO()
    img.save(buffer, "JPEG", quality=90)
    return base64.b64encode(buffer.getvalue()).decode("ascii")


def prepare_image(path: Path, auto_crop: bool = False) -> str:
    """Photo prête pour le modèle : JPEG en base64, côté long MAX_SIDE px."""
    return encode_jpeg(load_image(path, MAX_SIDE, auto_crop))


@dataclass
class VisionResult:
    extraction: dict
    model: str
    seconds: float  # temps total vu par le client
    prompt_tokens: int | None = None  # tokens d'entrée (images comprises) : à comparer à num_ctx
    output_tokens: int | None = None
    load_seconds: float | None = None  # temps de chargement du modèle (0 s'il était déjà en mémoire)


class VisionError(RuntimeError):
    pass


_capabilities_cache: dict[tuple[str, str], list[str]] = {}


async def model_capabilities(
    ollama_url: str, model: str, transport: httpx.AsyncBaseTransport | None = None
) -> list[str]:
    """Capacités annoncées par Ollama ("vision", "thinking"...), mémorisées par modèle."""
    key = (ollama_url, model)
    if key not in _capabilities_cache:
        try:
            async with httpx.AsyncClient(timeout=30, transport=transport) as client:
                response = await client.post(f"{ollama_url.rstrip('/')}/api/show", json={"model": model})
        except httpx.HTTPError as exc:
            raise VisionError(f"Ollama injoignable sur {ollama_url} : {exc}") from exc
        if response.status_code != 200:
            raise VisionError(
                f"Modèle {model} absent d'Ollama ({response.status_code}) : ollama pull {model}"
            )
        _capabilities_cache[key] = response.json().get("capabilities") or []
    return _capabilities_cache[key]


async def chat_json(
    images: list[str],
    prompt: str,
    schema: dict,
    *,
    ollama_url: str,
    model: str,
    num_ctx: int = 4096,
    max_output_tokens: int = MAX_OUTPUT_TOKENS,
    timeout: float = 300.0,
    transport: httpx.AsyncBaseTransport | None = None,
) -> VisionResult:
    """Un message (texte + images en base64) au modèle, réponse JSON imposée par `schema`."""
    capabilities = await model_capabilities(ollama_url, model, transport=transport)
    if "vision" not in capabilities:
        raise VisionError(f"Le modèle {model} ne lit pas les images (capacités : {capabilities})")
    payload = {
        "model": model,
        "messages": [{"role": "user", "content": prompt, "images": images}],
        "format": schema,
        "stream": False,
        "keep_alive": "30m",
        "options": {"temperature": 0, "num_ctx": num_ctx, "num_predict": max_output_tokens},
    }
    if "thinking" in capabilities:
        # Phase de "réflexion" désactivée : bien plus lente, et inutile pour une extraction de texte
        payload["think"] = False
    start = time.perf_counter()
    try:
        async with httpx.AsyncClient(timeout=timeout, transport=transport) as client:
            response = await client.post(f"{ollama_url.rstrip('/')}/api/chat", json=payload)
    except httpx.HTTPError as exc:
        raise VisionError(f"Ollama injoignable sur {ollama_url} : {exc}") from exc
    elapsed = time.perf_counter() - start
    if response.status_code != 200:
        raise VisionError(f"Ollama a répondu {response.status_code} : {response.text[:300]}")
    try:
        data = response.json()
    except ValueError as exc:
        raise VisionError(f"Réponse d'Ollama illisible : {response.text[:300]}") from exc
    content = data.get("message", {}).get("content", "")
    if data.get("done_reason") == "length":
        raise VisionError(
            f"Réponse du modèle tronquée (plus de {max_output_tokens} tokens) : "
            "réessayer avec une photo plus nette, ou saisir l'objet à la main."
        )
    try:
        parsed = json.loads(content)
    except json.JSONDecodeError as exc:
        raise VisionError(f"Réponse du modèle non JSON : {content[:300]}") from exc
    if not isinstance(parsed, dict):
        raise VisionError(f"Réponse du modèle inattendue : {content[:300]}")
    return VisionResult(
        extraction=parsed,
        model=model,
        seconds=elapsed,
        prompt_tokens=data.get("prompt_eval_count"),
        output_tokens=data.get("eval_count"),
        load_seconds=(data.get("load_duration") or 0) / 1e9,
    )


async def identify(
    images: list[Path],
    *,
    ollama_url: str,
    model: str,
    num_ctx: int = 4096,
    auto_crop: bool = False,
    timeout: float = 300.0,
    transport: httpx.AsyncBaseTransport | None = None,  # injecté par les tests
) -> VisionResult:
    """Envoie 1 ou 2 photos (avers, revers) au modèle et renvoie l'extraction structurée."""
    if not 1 <= len(images) <= 2:
        raise ValueError("1 ou 2 images attendues (avers, revers)")
    encoded = await asyncio.gather(*(asyncio.to_thread(prepare_image, p, auto_crop) for p in images))
    prompt = PROMPT.format(
        sides=SIDES_TWO if len(images) == 2 else SIDES_ONE, max_inscriptions=MAX_INSCRIPTIONS
    )
    result = await chat_json(
        list(encoded), prompt, EXTRACTION_SCHEMA,
        ollama_url=ollama_url, model=model, num_ctx=num_ctx, timeout=timeout, transport=transport,
    )
    apply_country_marks(result.extraction)
    return result
