import importlib.util
import os

import boto3
import pytest
from moto import mock_aws

BUCKET = "test-bucket"
_INDEX = os.path.join(os.path.dirname(__file__), "..", "index.py")


@pytest.fixture
def share(monkeypatch):
    for key, value in {
        "AWS_ACCESS_KEY_ID": "testing",
        "AWS_SECRET_ACCESS_KEY": "testing",
        "AWS_DEFAULT_REGION": "ap-northeast-1",
        "S3_BUCKET": BUCKET,
    }.items():
        monkeypatch.setenv(key, value)
    with mock_aws():
        boto3.client("s3").create_bucket(Bucket=BUCKET, CreateBucketConfiguration={"LocationConstraint": "ap-northeast-1"})
        spec = importlib.util.spec_from_file_location("dashboard_share_index", _INDEX)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        yield module
