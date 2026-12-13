"""Account configuration loader."""
from __future__ import annotations

import json
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
ACCOUNTS_FILE = ROOT / "accounts.json"


@dataclass
class Account:
    label: str
    garena_id: str
    password: str
    enabled: bool = True

    @property
    def ready(self) -> bool:
        return bool(self.garena_id) and bool(self.password)


def load_accounts() -> list[Account]:
    if not ACCOUNTS_FILE.exists():
        raise FileNotFoundError(f"missing {ACCOUNTS_FILE}")
    data = json.loads(ACCOUNTS_FILE.read_text(encoding="utf-8"))
    accounts = []
    for i, a in enumerate(data.get("accounts", []), start=1):
        accounts.append(
            Account(
                label=a.get("label") or f"acc{i}",
                garena_id=str(a.get("garena_id", "")).strip(),
                password=str(a.get("password", "")).strip(),
                enabled=bool(a.get("enabled", True)),
            )
        )
    return accounts


def get_account(label: str) -> Account:
    for a in load_accounts():
        if a.label == label:
            return a
    raise KeyError(f"account not found: {label}")


def status() -> str:
    lines = []
    for a in load_accounts():
        state = "READY" if a.ready else ("CHUA-DIEN-CREDENTIALS" if a.enabled else "DISABLED")
        lines.append(f"{a.label}: {state}")
    return "\n".join(lines)
