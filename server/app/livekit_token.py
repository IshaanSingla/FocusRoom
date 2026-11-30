"""LiveKit access tokens ("call passes"), made with the standard library.

A LiveKit token is a JWT signed with HMAC-SHA256 using your API secret. LiveKit
checks the signature, so only our server (which holds the secret) can let someone
into a call, and only into the one call room named inside the token.

https://docs.livekit.io/home/get-started/authentication/
"""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import time


def _b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def make_token(
    api_key: str,
    api_secret: str,
    *,
    identity: str,
    name: str,
    room: str,
    ttl_s: int = 2 * 3600,
    now: int | None = None,
) -> str:
    issued = int(time.time()) if now is None else now
    header = {"alg": "HS256", "typ": "JWT"}
    claims = {
        "iss": api_key,
        "sub": identity,
        "name": name,
        "jti": f"{identity}-{issued}",
        "nbf": issued - 10,  # tolerate small clock differences
        "exp": issued + ttl_s,
        "video": {
            "room": room,
            "roomJoin": True,
            "canPublish": True,
            "canSubscribe": True,
            "canPublishData": True,
        },
    }
    signing_input = (
        _b64url(json.dumps(header, separators=(",", ":")).encode())
        + "."
        + _b64url(json.dumps(claims, separators=(",", ":")).encode())
    )
    signature = hmac.new(api_secret.encode(), signing_input.encode(), hashlib.sha256).digest()
    return signing_input + "." + _b64url(signature)
