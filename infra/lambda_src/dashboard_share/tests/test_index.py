"""預かって渡すだけのAPI。書く側・読む側の認証と、受け取る形を確かめる。"""

import base64
import hashlib

import pytest
from botocore.exceptions import ClientError

KEY = "ab" * 32
TEXT = "X4DASH 1\nend 1800000000\noutside 6.8\n"


def put(share, text=TEXT, key=KEY, scopes=("car-dashboard/write",), encoded=False, reader=None):
    body = base64.b64encode(text.encode()).decode() if encoded else text
    return share.handler({
        "headers": {"x-reader-sha256": hashlib.sha256(key.encode()).hexdigest() if reader is None else reader},
        "requestContext": {"http": {"method": "PUT"}, "authorizer": {"jwt": {"claims": {}, "scopes": list(scopes)}}},
        "body": body, "isBase64Encoded": encoded,
    }, None)["statusCode"]


def get(share, authorization=f"Bearer {KEY}"):
    headers = {} if authorization is None else {"authorization": authorization}
    got = share.handler({"headers": headers, "requestContext": {"http": {"method": "GET"}}}, None)
    return got["statusCode"], got["body"]


@pytest.mark.parametrize("encoded", [False, True])
def test_returns_what_was_put_last(share, encoded):
    assert put(share, TEXT.replace("6.8", "1.0")) == 204
    assert put(share, encoded=encoded) == 204
    assert get(share) == (200, TEXT)


def test_nothing_put_yet(share):
    assert get(share) == (401, "")


@pytest.mark.parametrize("authorization", [None, "", "Bearer ", f"Basic {KEY}", KEY, "Bearer " + "cd" * 32,
                                           "Bearer " + hashlib.sha256(KEY.encode()).hexdigest(), f"Bearer {KEY}\n", "Bearer あ"])
def test_wrong_key_is_refused(share, authorization):
    put(share)
    assert get(share, authorization) == (401, "")


def test_changing_the_key_stops_the_old_one(share):
    put(share)
    put(share, key="ef" * 32)
    assert get(share) == (401, "")
    assert get(share, "Bearer " + "ef" * 32) == (200, TEXT)


@pytest.mark.parametrize("scopes", [(), ("car-dashboard/read",), ("car-mcp/read",)])
def test_put_needs_write_scope(share, scopes):
    assert put(share, scopes=scopes) == 403
    assert get(share) == (401, "")


@pytest.mark.parametrize("bad", [{"text": ""}, {"text": "<html>"}, {"text": "X4DASH 1\n" + "x" * 16384}, {"reader": ""}, {"reader": "x" * 64}])
def test_broken_put_keeps_the_last(share, bad):
    put(share)
    assert put(share, **bad) == 400
    assert get(share) == (200, TEXT)


def test_broken_base64_is_refused(share):
    event = {"headers": {"x-reader-sha256": "0" * 64}, "body": "***", "isBase64Encoded": True,
             "requestContext": {"http": {"method": "PUT"}, "authorizer": {"jwt": {"scopes": ["car-dashboard/write"]}}}}
    assert share.handler(event, None)["statusCode"] == 400


def test_s3_trouble_is_502_and_missing_permission_is_401(share, monkeypatch):
    def fail(code):
        def call(**_):
            raise ClientError({"Error": {"Code": code}}, "GetObject")
        return call
    monkeypatch.setattr(share.s3, "get_object", fail("SlowDown"))
    assert get(share) == (502, "")
    monkeypatch.setattr(share.s3, "get_object", fail("AccessDenied"))
    assert get(share) == (401, "")


def test_nothing_secret_is_logged(share, caplog):
    put(share)
    get(share)
    get(share, "Bearer " + "cd" * 32)
    assert KEY not in caplog.text and "6.8" not in caplog.text and "cdcd" not in caplog.text
