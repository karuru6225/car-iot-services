"""ダッシュボード用の時系列。battery.pyと違い、機械が読むので値はそのままの数で返す。

電流は返さない。受け取る側が積算電荷量（ah）の差から平均を出す（5分に1回の瞬間値より正確なため）。"""

from datetime import datetime, timedelta, timezone

from .aws import AwsGateway, partition_filters
from .config import Config
from .thresholds import SERIES_HOURS, SERIES_MARGIN_MINUTES
from .timeutil import parse_sensor_ts, sensor_ts


def _series_sql(cfg: Config, start: datetime, end: datetime) -> str:
    where = " AND ".join(
        partition_filters(start, end)
        + [
            "type = 'battery'",
            f"device_id = '{cfg.device_id}'",
            f"ts >= '{sensor_ts(start)}'",
            f"ts <= '{sensor_ts(end)}'",
        ]
    )
    return f"SELECT ts, main, sub, ah FROM sensor_data WHERE {where} ORDER BY ts"


def _battery_rows(rows: list[dict]) -> list[list]:
    """[時刻（エポック秒）, メインV, サブV, 積算Ah] を古い順に。同じ時刻の重複は1件にする。"""
    by_ts = {
        int(parse_sensor_ts(r["ts"]).timestamp()): [r.get("main"), r.get("sub"), r.get("ah")]
        for r in rows
    }
    return [[ts, *values] for ts, values in sorted(by_ts.items())]


def _charging(events: list[dict], start: int, shadow: dict | None) -> list[list]:
    """サブ→メイン充電リレーの状態を [時刻, ONか] で返す。先頭は期間の始まりの状態。分からなければ空。

    記録は変化した瞬間だけなので、期間より前の状態は最初の変化のfromから、変化が無ければ
    Shadowの今の値から求める。fromがnull（化けた値の補正でキーが消えた直後）なら、toの逆とみなす。"""
    changes = [(e["ts"], e["changes"]["charging"]) for e in events if "charging" in e["changes"]]
    if not changes:
        now = (shadow or {}).get("state", {}).get("reported", {}).get("charging")
        return [[start, now]] if isinstance(now, bool) else []

    first = changes[0][1]
    before = first.get("from")
    result = [[start, before if isinstance(before, bool) else not first["to"]]]
    for ts, change in changes:
        if change["to"] != result[-1][1]:
            result.append([ts, change["to"]])
    return result


def battery_series(gw: AwsGateway, cfg: Config, now: datetime | None = None) -> dict:
    now = now or datetime.now(timezone.utc)
    start = now - timedelta(hours=SERIES_HOURS, minutes=SERIES_MARGIN_MINUTES)
    start_ts, now_ts = int(start.timestamp()), int(now.timestamp())
    events = gw.shadow_events(cfg.device_id, start_ts, now_ts)
    return {
        "now": now_ts,
        "start": start_ts,
        "battery": _battery_rows(gw.query(_series_sql(cfg, start, now))),
        "charging": _charging(events, start_ts, gw.get_shadow(cfg.device_id)),
        # この時刻をまたぐahの差は、補正値の変更による飛びを含むので電流にしてはいけない
        "ah_offset_changed": [e["ts"] for e in events if "ah_offset" in e["changes"]],
    }
