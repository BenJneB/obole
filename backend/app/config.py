"""Configuration de l'outil catalogue, lue depuis le fichier .env à la racine du dépôt."""

from functools import lru_cache
from pathlib import Path

from pydantic import SecretStr
from pydantic_settings import BaseSettings, SettingsConfigDict

# backend/app/config.py -> racine du dépôt = 2 niveaux au-dessus de backend/app
REPO_ROOT = Path(__file__).resolve().parents[2]


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=REPO_ROOT / ".env", env_file_encoding="utf-8", extra="ignore"
    )

    # Dossier de la base SQLite du cache Numista (relatif à la racine du dépôt ou absolu)
    data_dir: Path = Path("./data")

    numista_api_key: SecretStr = SecretStr("")
    numista_base_url: str = "https://api.numista.com/v3"
    numista_monthly_quota: int = 2000

    @property
    def data_path(self) -> Path:
        """DATA_DIR résolu : relatif à la racine du dépôt s'il n'est pas absolu."""
        return self.data_dir if self.data_dir.is_absolute() else (REPO_ROOT / self.data_dir).resolve()


@lru_cache
def get_settings() -> Settings:
    return Settings()
