"""API Gateway（ペイロード2.0）とのやり取り。index.py・dashboard.pyの両方の入口が使う。"""

import json


def respond(status: int, body: dict | None = None, headers: dict | None = None) -> dict:
    return {
        "statusCode": status,
        "headers": {"Content-Type": "application/json", **(headers or {})},
        "body": "" if body is None else json.dumps(body, ensure_ascii=False),
    }


def has_scope(event: dict, required: str) -> bool:
    try:
        jwt = event["requestContext"]["authorizer"]["jwt"]
    except (KeyError, TypeError):
        return False
    scopes = jwt.get("scopes") or jwt.get("claims", {}).get("scope", "").split()
    return required in scopes
