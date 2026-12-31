"""ダッシュボード用の時系列と、その入口（dashboard.py）を確かめる。"""

import json
from datetime import datetime, timezone
from decimal import Decimal

import boto3
import pytest
from moto import mock_aws

from car_mcp_fakes import FakeGateway
from carmcp.aws import AthenaError, AwsGateway
from carmcp.series import battery_series

NOW = datetime(2026, 9, 19, 3, 0, tzinfo=timezone.utc)
NOW_TS = int(NOW.timestamp())
START_TS = NOW_TS - (24 * 60 + 30) * 60


def _change(ts, key, before, after):
    return {"ts": ts, "changes": {key: {"from": before, "to": after}}}


def _shadow(charging):
    return {"state": {"reported": {"charging": charging}}}


def _charging(cfg, events=(), shadow=None):
    return battery_series(FakeGateway(events=list(events), shadow=shadow), cfg, NOW)["charging"]


def test_計測を古い順の数の列で返し重複は1件にする(cfg):
    rows = [
        {"ts": "2026-09-19T02:55:00Z", "main": 12.4, "sub": 13.1, "ah": 210.5},
        {"ts": "2026-09-19T02:50:00Z", "main": 12.5, "sub": 13.2, "ah": 210.6},
        {"ts": "2026-09-19T02:55:00Z", "main": 12.4, "sub": 13.1, "ah": 210.5},
        {"ts": "2026-09-19T02:45:00Z", "main": 12.5, "sub": None, "ah": None},
    ]
    result = battery_series(FakeGateway(query_results=[rows]), cfg, NOW)
    assert result["now"] == NOW_TS and result["start"] == START_TS
    assert result["battery"] == [
        [NOW_TS - 900, 12.5, None, None],
        [NOW_TS - 600, 12.5, 13.2, 210.6],
        [NOW_TS - 300, 12.4, 13.1, 210.5],
    ]


def test_SQLは対象装置と期間に絞る(cfg):
    gw = FakeGateway()
    battery_series(gw, cfg, NOW)
    sql = gw.queries[0]
    assert "device_id = 'esp32-gw-aabbccddeeff'" in sql and "type = 'battery'" in sql
    assert "ts >= '2026-09-18T02:30:00Z'" in sql and "ts <= '2026-09-19T03:00:00Z'" in sql
    assert "day IN ('18', '19')" in sql


def test_充電は始まりの状態と変化した時刻を返す(cfg):
    events = [_change(START_TS + 100, "charging", False, True), _change(START_TS + 200, "charging", True, False)]
    assert _charging(cfg, events, _shadow(False)) == [
        [START_TS, False], [START_TS + 100, True], [START_TS + 200, False]]


def test_期間の始まりに充電中だったことが分かる(cfg):
    assert _charging(cfg, [_change(START_TS + 100, "charging", True, False)]) == [[START_TS, True], [START_TS + 100, False]]


def test_変化が無ければ今の状態が続いていたとみなす(cfg):
    old = _change(START_TS - 1, "charging", True, False)
    assert _charging(cfg, [old], _shadow(True)) == [[START_TS, True]]


@pytest.mark.parametrize("shadow", [None, {}, _shadow(None), _shadow("on")])
def test_充電の状態が分からなければ空(cfg, shadow):
    assert _charging(cfg, (), shadow) == []


def test_キーが一度消えて戻った記録でも状態を取り違えない(cfg):
    # 充電中にキーが消え（記録されない）、同じtrueで戻ると from=None, to=true になる
    events = [_change(START_TS + 100, "charging", False, True), _change(START_TS + 150, "charging", None, True),
              _change(START_TS + 200, "charging", True, False)]
    assert _charging(cfg, events) == [[START_TS, False], [START_TS + 100, True], [START_TS + 200, False]]
    assert _charging(cfg, [_change(START_TS + 100, "charging", None, True)]) == [[START_TS, False], [START_TS + 100, True]]


def test_積算電荷の補正値を変えた時刻を返す(cfg):
    events = [_change(START_TS + 50, "ah_offset", 200, 210), _change(START_TS + 60, "chg_stop_v", 12.5, 12.6)]
    assert battery_series(FakeGateway(events=events), cfg, NOW)["ah_offset_changed"] == [START_TS + 50]


def test_DynamoDBから対象装置の期間内だけを古い順に全ページ読む(cfg, monkeypatch):
    for key in ("AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY"):
        monkeypatch.setenv(key, "testing")
    monkeypatch.setenv("AWS_DEFAULT_REGION", "ap-northeast-1")
    with mock_aws():
        table = boto3.resource("dynamodb").create_table(
            TableName=cfg.shadow_events_table, BillingMode="PAY_PER_REQUEST",
            KeySchema=[{"AttributeName": "device_id", "KeyType": "HASH"}, {"AttributeName": "ts", "KeyType": "RANGE"}],
            AttributeDefinitions=[{"AttributeName": "device_id", "AttributeType": "S"},
                                  {"AttributeName": "ts", "AttributeType": "N"}])
        # 1件300KBにして、1回の応答の上限（1MB）を超えさせる
        for ts in (250, 100, 99, 200, 150, 300, 301):
            table.put_item(Item={"device_id": cfg.device_id, "ts": ts, "pad": "x" * 300_000,
                                 "changes": {"charging": {"from": False, "to": True}, "chg_stop_v": {"to": Decimal("12.5")}}})
        table.put_item(Item={"device_id": "other", "ts": 200, "changes": {}})

        events = AwsGateway(cfg).shadow_events(cfg.device_id, 100, 300)
        assert [e["ts"] for e in events] == [100, 150, 200, 250, 300]
        assert events[0]["changes"]["charging"] == {"from": False, "to": True}

        # DynamoDBの数（Decimal）が混ざっていてもJSONにできる
        shifted = [{**e, "ts": START_TS + e["ts"]} for e in events]
        json.dumps(battery_series(FakeGateway(events=shifted), cfg, NOW))


def _event(scopes=("car-dashboard/read",)):
    return {"requestContext": {"http": {"method": "GET"}, "authorizer": {"jwt": {"claims": {}, "scopes": list(scopes)}}}}


def test_入口は時系列を返しキャッシュさせない(dashboard):
    resp = dashboard.handler(_event(), None)
    assert resp["statusCode"] == 200 and resp["headers"]["Cache-Control"] == "no-store"
    assert set(json.loads(resp["body"])) == {"now", "start", "battery", "charging", "ah_offset_changed"}


@pytest.mark.parametrize("scopes", [(), ("car-mcp/read",)])
def test_mnemosyneのスコープでは呼べない(dashboard, scopes):
    assert dashboard.handler(_event(scopes), None)["statusCode"] == 403


def test_ダッシュボードのスコープでmcpは呼べない(car_mcp):
    assert car_mcp.handler(_event(), None)["statusCode"] == 403


def test_取得に失敗したら502で中身を漏らさない(dashboard, monkeypatch):
    def fail(sql):
        raise AthenaError("SELECT secret")
    monkeypatch.setattr(dashboard.gw, "query", fail)
    resp = dashboard.handler(_event(), None)
    assert resp["statusCode"] == 502 and "secret" not in resp["body"]
