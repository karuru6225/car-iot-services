import importlib.util
import os
import sys

import pytest

_LAMBDA_DIR = os.path.join(os.path.dirname(__file__), "..")
sys.path.insert(0, _LAMBDA_DIR)  # carmcp パッケージ
sys.path.insert(0, os.path.dirname(__file__))  # car_mcp_fakes

from car_mcp_fakes import FakeGateway  # noqa: E402
from carmcp.config import Config  # noqa: E402


@pytest.fixture
def cfg() -> Config:
    return Config(
        device_id="esp32-gw-aabbccddeeff",
        obd_device_id="car-iot-aabbcc",
        s3_bucket="bucket",
        athena_database="iot_monitor",
        athena_workgroup="iot-monitor",
        iot_endpoint="https://example-ats.iot.ap-northeast-1.amazonaws.com",
        shadow_events_table="shadow-events",
        expose_location=False,
    )


def _load(monkeypatch, name):
    """入口のファイルを毎回新しいモジュールとしてロードし、AWSへの読み取りを偽物に差し替えて返す。
    ロード時に環境変数を読みboto3のクライアントを作るので、先に環境変数を入れる。"""
    for key, value in {
        "AWS_ACCESS_KEY_ID": "testing",
        "AWS_SECRET_ACCESS_KEY": "testing",
        "AWS_DEFAULT_REGION": "ap-northeast-1",
        "CAR_DEVICE_ID": "esp32-gw-aabbccddeeff",
        "S3_BUCKET": "bucket",
        "ATHENA_DATABASE": "iot_monitor",
        "ATHENA_WORKGROUP": "iot-monitor",
        "IOT_ENDPOINT": "https://example-ats.iot.ap-northeast-1.amazonaws.com",
        "SHADOW_EVENTS_TABLE": "shadow-events",
    }.items():
        monkeypatch.setenv(key, value)
    spec = importlib.util.spec_from_file_location(f"car_mcp_{name}", os.path.join(_LAMBDA_DIR, f"{name}.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    monkeypatch.setattr(module, "gw", FakeGateway())
    return module


@pytest.fixture
def car_mcp(monkeypatch):
    return _load(monkeypatch, "index")


@pytest.fixture
def dashboard(monkeypatch):
    return _load(monkeypatch, "dashboard")
