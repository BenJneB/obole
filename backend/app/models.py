"""Tables SQLite (SQLModel) : cache des réponses Numista et compteur de quota.

Toute modification de schéma doit être accompagnée d'une migration dans db.py.
"""

from datetime import UTC, datetime

from sqlmodel import Field, SQLModel


def utcnow() -> datetime:
    return datetime.now(UTC)


class NumistaCache(SQLModel, table=True):
    __tablename__ = "numista_cache"

    key: str = Field(primary_key=True)  # chemin + paramètres triés
    response_json: str
    fetched_at: datetime = Field(default_factory=utcnow)


class ApiUsage(SQLModel, table=True):
    __tablename__ = "api_usage"

    month: str = Field(primary_key=True)  # "2026-11"
    numista_requests: int = 0
