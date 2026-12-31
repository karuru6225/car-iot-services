"""
ダッシュボード（家のサーバー経由で電子ペーパー端末に出す）向けの、電池の時系列API（API Gateway → Lambda）

経路: GET /dashboard/battery
認証: car_mcpと同じ形の、ダッシュボード専用のCognito M2Mクライアント＋スコープ car-dashboard/read。
      クライアントとスコープを分けてあるので、mnemosyneのトークンでここは呼べず、逆もできない

AWSの読み取りはcar_mcpと同じ部品（carmcp/）を使う。読み取り専用で、車に作用する機能は置かない。
"""

import logging

from botocore.exceptions import BotoCoreError, ClientError

from carmcp.aws import AthenaError, AwsGateway
from carmcp.config import load_config
from carmcp.http import has_scope, respond
from carmcp.series import battery_series

logger = logging.getLogger()
logger.setLevel(logging.INFO)

REQUIRED_SCOPE = "car-dashboard/read"

cfg = load_config()
gw = AwsGateway(cfg)


def handler(event, context):
    if not has_scope(event, REQUIRED_SCOPE):
        return respond(403, {"error": "forbidden"})
    try:
        return respond(200, battery_series(gw, cfg), {"Cache-Control": "no-store"})
    except (AthenaError, BotoCoreError, ClientError):
        logger.exception("AWSからのデータ取得に失敗")
        return respond(502, {"error": "unavailable"})
