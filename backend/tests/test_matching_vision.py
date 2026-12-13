"""Stratégie de recherche Numista et client Ollama (simulé)."""

import asyncio

import pytest

from app.services import matching, vision

from .conftest import EXTRACTION, ISSUERS, ISSUERS_FR, OLLAMA_URL

# --- correspondance pays -> émetteur ----------------------------------------------------------


@pytest.fixture
def index() -> matching.IssuerIndex:
    return matching.IssuerIndex(ISSUERS, ISSUERS_FR)


@pytest.mark.parametrize(
    ("country", "code"),
    [
        ("France", "france"),  # pays préféré au regroupement "france_section"
        ("Allemagne", "germany"),  # nom français
        ("USA", "united-states"),  # alias
        ("European Union", "zone_euro"),
        ("Germny", "germany"),  # faute de frappe : correspondance floue
        ("Atlantis", None),
        (None, None),
    ],
)
def test_issuer_match(index, country, code):
    assert index.match(country)[0] == code


@pytest.mark.parametrize(
    ("country", "code"),
    [
        # Mot court contenu dans un nom long : rejeté (WRatio les notait 90)
        ("Marianne", None),  # lu sur une 2 euro française -> donnait des quarters américains
        ("Paris", None),
        ("Republic", None),
        ("None", None),  # « pas de pays » écrit en toutes lettres par le modèle
        ("Unknown", None),
        ("RF", "france"),  # alias
        ("République Française", "france"),
        ("Federal Republic of Germany", "germany_frg"),  # nom long, ordre différent : accepté
    ],
)
def test_issuer_match_rejects_partial_names(country, code):
    issuers = [
        {"code": "france", "name": "France"},
        {"code": "northern_mariana_islands", "name": "Northern Mariana Islands"},
        {"code": "mariannes_fr", "name": "Îles Mariannes du Nord"},
        {"code": "ertl_notgeld", "name": "Ertl, Parish of"},
        {"code": "alcatraz", "name": "Alcatraz, Free Republic of"},
        {"code": "senons_gaule", "name": "Senones"},
        {"code": "unknown", "name": "Unknown"},
        {"code": "germany_frg", "name": "Germany, Federal Republic of"},
    ]
    assert matching.IssuerIndex(issuers, []).match(country)[0] == code


# --- requêtes ----------------------------------------------------------------------------------


def test_queries_precise_to_broad():
    queries = matching.build_queries(EXTRACTION, "france", 147)
    assert queries[0] == {"issuer": "france", "object_type": 147, "q": "2 Euro", "date": "2012"}
    assert queries[1] == {"issuer": "france", "object_type": 147, "q": "2 Euro"}
    assert len(queries) == matching.MAX_SEARCHES


def test_year_not_visible_is_not_used():
    queries = matching.build_queries({**EXTRACTION, "year_visible": False}, "france", 147)
    assert all("date" not in q or q["date"] is None for q in queries)


def test_commemorative_searches_subject_first():
    """Défaut du POC : 10 euro Nebra 2008 absent des 5 premiers résultats de « 10 Euro » + 2008."""
    extraction = {
        **EXTRACTION, "country": "Germany", "denomination_text": "10 Euro", "currency": "euro",
        "year": 2008, "is_commemorative_guess": True,
        "search_keywords": ["10 Euro", "Germany", "Nebra", "sky disc"],
    }
    assert matching.design_keywords(extraction, "germany") == ["Nebra", "sky disc"]
    queries = matching.build_queries(extraction, "germany", 147)
    assert queries[0]["q"] == "10 Euro Nebra"
    assert queries[0]["date"] == "2008"
    assert queries[1]["q"] == "10 Euro"


def test_no_denomination_uses_keywords():
    extraction = {**EXTRACTION, "denomination_text": None, "search_keywords": ["Hadrian", "denarius"]}
    assert matching.build_queries(extraction, None, None) == [
        {"issuer": None, "object_type": None, "q": "Hadrian denarius"}
    ]


def test_find_candidates_stops_at_first_hit(numista_client, fake_numista):
    calls = []

    def types(params):
        calls.append(params)
        if "date" in params:
            return {"count": 0, "types": []}  # première requête vide -> on élargit
        return {"count": 1, "types": [{"id": 5, "title": "2 Euro", "issuer": {"name": "France"}}]}

    fake_numista.types_handler = types
    index = asyncio.run(matching.load_issuer_index(numista_client))
    type_ids = asyncio.run(matching.object_type_ids(numista_client))
    assert type_ids == {"coin": 147, "banknote": 18, "token": 3}
    result = asyncio.run(matching.find_candidates(numista_client, index, EXTRACTION, type_ids))
    assert [c.id for c in result.candidates] == [5]
    assert [q["results"] for q in result.queries] == [0, 1]
    assert len(calls) == 2


# --- vision (Ollama simulé) ------------------------------------------------------------------------


def identify(fake_ollama, tmp_path, jpeg, n=2):
    paths = []
    for i in range(n):
        path = tmp_path / f"{i}.jpg"
        path.write_bytes(jpeg)
        paths.append(path)
    return asyncio.run(vision.identify(
        paths, ollama_url=OLLAMA_URL, model="test-vision:1b", transport=fake_ollama.transport
    ))


def test_vision_payload(fake_ollama, tmp_path, jpeg):
    result = identify(fake_ollama, tmp_path, jpeg)
    assert result.extraction == EXTRACTION
    payload = fake_ollama.chat_payloads[0]
    assert len(payload["messages"][0]["images"]) == 2
    assert "obverse" in payload["messages"][0]["content"]
    assert payload["format"] == vision.EXTRACTION_SCHEMA
    assert payload["options"]["temperature"] == 0
    # Défaut du POC : réponse sans limite -> JSON tronqué
    assert payload["options"]["num_predict"] == vision.MAX_OUTPUT_TOKENS
    assert vision.EXTRACTION_SCHEMA["properties"]["inscriptions"]["maxItems"] == vision.MAX_INSCRIPTIONS
    assert "think" not in payload


def test_vision_disables_thinking(fake_ollama, tmp_path, jpeg):
    fake_ollama.capabilities = ["completion", "vision", "thinking"]
    identify(fake_ollama, tmp_path, jpeg, n=1)
    assert fake_ollama.chat_payloads[0]["think"] is False


def test_vision_truncated_answer(fake_ollama, tmp_path, jpeg):
    fake_ollama.done_reason = "length"
    with pytest.raises(vision.VisionError, match="tronquée"):
        identify(fake_ollama, tmp_path, jpeg)


def test_vision_not_json(fake_ollama, tmp_path, jpeg):
    fake_ollama.raw_content = "Je ne sais pas"
    with pytest.raises(vision.VisionError, match="non JSON"):
        identify(fake_ollama, tmp_path, jpeg)


def test_vision_model_without_vision(fake_ollama, tmp_path, jpeg):
    fake_ollama.capabilities = ["completion"]
    with pytest.raises(vision.VisionError, match="ne lit pas les images"):
        identify(fake_ollama, tmp_path, jpeg)


def test_vision_ollama_down(fake_ollama, tmp_path, jpeg):
    fake_ollama.down = True
    with pytest.raises(vision.VisionError, match="injoignable"):
        identify(fake_ollama, tmp_path, jpeg)


def test_prepare_image_resizes(tmp_path):
    from .conftest import make_image

    path = tmp_path / "big.png"
    path.write_bytes(make_image(size=(3000, 1500), fmt="PNG"))
    import base64
    import io

    from PIL import Image

    with Image.open(io.BytesIO(base64.b64decode(vision.prepare_image(path)))) as img:
        assert img.format == "JPEG"
        assert max(img.size) == vision.MAX_SIDE


# --- corrections après lecture du modèle -------------------------------------------------------


@pytest.mark.parametrize(
    ("country", "inscriptions", "expected"),
    [
        ("Russia", ["25° ANNIVERSAIRE", "RF", "2017"], "France"),  # vraie lecture de gemma4:e4b
        ("Germany", ["République Française"], "France"),
        (None, ["ESPAÑA 2005"], "Spain"),
        ("Germany", ["FRANKFURT", "BRF"], "Germany"),  # « RF » dans un mot : ignoré
        ("Russia", ["РФ"], "Russia"),  # cyrillique : ce n'est pas la marque française
        ("Japan", [], "Japan"),
    ],
)
def test_country_marks_override_model_country(country, inscriptions, expected):
    extraction = {"country": country, "inscriptions": inscriptions, "search_keywords": []}
    assert vision.apply_country_marks(extraction)["country"] == expected


def test_country_mark_drops_keywords_of_wrong_country():
    extraction = {
        "country": "Russia", "inscriptions": ["RF"],
        "search_keywords": ["Russia", "25th Anniversary", "RF"],
    }
    assert vision.apply_country_marks(extraction)["search_keywords"] == ["25th Anniversary"]


def test_results_ranked_by_exact_denomination_then_single_year():
    # Ordre réel de Numista pour « 2 Euro », France, 2017 (extrait) : la bonne fiche était 10e
    types = [
        {"id": 98, "title": "2 Euro Cents", "min_year": 1999, "max_year": 2026},
        {"id": 6375, "title": "1 Euro (2nd map)", "min_year": 2007, "max_year": 2021},
        {"id": 6376, "title": "2 Euros (2nd map)", "min_year": 2007, "max_year": 2021},
        {"id": 102697, "title": "2 Euros (Auguste Rodin)", "min_year": 2017, "max_year": 2017},
        {"id": 122799, "title": "2 Euros (Pink ribbon)", "min_year": 2017, "max_year": 2017},
        {"id": 98701, "title": "20 Euros Marianne (liberty)", "min_year": 2017, "max_year": 2017},
    ]
    extraction = {
        "denomination_text": "2 Euro", "year": 2017, "year_visible": True,
        "is_commemorative_guess": True,
    }
    ranked = [t["id"] for t in matching.rank_types(types, extraction)]
    assert ranked[:3] == [102697, 122799, 6376]
    # Sans valeur lue, l'ordre de Numista est conservé
    assert matching.rank_types(types, {}) == types
