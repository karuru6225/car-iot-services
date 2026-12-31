"""
家のサーバーがまとめたダッシュボードの文を預かり、家の外にいる電子ペーパー端末に渡す（API Gateway → Lambda）

経路:
  PUT /dashboard/latest  家のサーバーが15分ごとに置く。毎回上書きし、履歴は持たない
  GET /dashboard/latest  端末が読む
認証:
  PUT は car_dashboard と同じCognito M2Mクライアントの、スコープ car-dashboard/write
  GET は家のサーバーが端末に渡した合言葉。ここには平文を置かず、PUT のときに届いた
  SHA-256（文と一緒にS3のメタデータへ入れる）と比べる。家のサーバーが合言葉を変えれば、
  次の PUT から古いものは使えない

文の中身（外気温・電池の値）と合言葉はログに出さない。
"""

import base64
import binascii
import hashlib
import hmac
import logging
import os
import re

import boto3
from botocore.exceptions import BotoCoreError, ClientError

logger = logging.getLogger()
logger.setLevel(logging.INFO)

BUCKET = os.environ["S3_BUCKET"]
KEY = "dashboard/latest.txt"
WRITE_SCOPE = "car-dashboard/write"
MAGIC = b"X4DASH "
MAX_BYTES = 16 * 1024 - 1  # 端末が受け取れる大きさ
_HEX64 = re.compile(r"[0-9a-f]{64}")

s3 = boto3.client("s3")


def _respond(status: int, body: str = "") -> dict:
    headers = {"Content-Type": "text/plain; charset=utf-8", "Cache-Control": "no-store"}
    return {"statusCode": status, "headers": headers, "body": body}


def _scopes(event: dict) -> list:
    jwt = ((event["requestContext"].get("authorizer") or {}).get("jwt")) or {}
    return jwt.get("scopes") or (jwt.get("claims") or {}).get("scope", "").split()


def _put(event: dict) -> dict:
    if WRITE_SCOPE not in _scopes(event):
        return _respond(403)
    reader = event["headers"].get("x-reader-sha256", "")
    body = event.get("body") or ""
    try:
        data = base64.b64decode(body, validate=True) if event.get("isBase64Encoded") else body.encode()
    except binascii.Error:
        return _respond(400)
    if not _HEX64.fullmatch(reader) or not data.startswith(MAGIC) or len(data) > MAX_BYTES:
        return _respond(400)
    s3.put_object(Bucket=BUCKET, Key=KEY, Body=data, ContentType="text/plain; charset=utf-8", Metadata={"reader": reader})
    return _respond(204)


def _get(event: dict) -> dict:
    kind, _, key = event["headers"].get("authorization", "").partition(" ")
    if kind != "Bearer" or not _HEX64.fullmatch(key):  # 形が違えばS3まで見に行かない
        return _respond(401)
    try:
        found = s3.get_object(Bucket=BUCKET, Key=KEY)
    except ClientError as e:
        # s3:ListBucket を付けていないので、無いときは AccessDenied になる
        if e.response.get("Error", {}).get("Code") not in ("NoSuchKey", "AccessDenied"):
            raise
        logger.warning("まだ置かれていないか、読む権限がない")
        return _respond(401)
    if not hmac.compare_digest(hashlib.sha256(key.encode()).hexdigest(), found["Metadata"].get("reader", "")):
        return _respond(401)
    return _respond(200, found["Body"].read().decode())


def handler(event, context):
    try:
        return _put(event) if event["requestContext"]["http"]["method"] == "PUT" else _get(event)
    except (BotoCoreError, ClientError):
        logger.exception("S3とのやり取りに失敗")
        return _respond(502)
