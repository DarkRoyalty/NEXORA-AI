"""S3-compatible artifact storage with short-lived signed download links."""
from __future__ import annotations

import os
from pathlib import Path
from urllib.parse import urlparse

import boto3
from botocore.exceptions import ClientError
from botocore.client import Config


def _client():
    endpoint = os.getenv("S3_ENDPOINT", "http://minio:9000")
    parsed = urlparse(endpoint)
    return boto3.client(
        "s3",
        endpoint_url=endpoint,
        aws_access_key_id=os.getenv("S3_ACCESS_KEY", "minio"),
        aws_secret_access_key=os.getenv("S3_SECRET_KEY", ""),
        region_name=os.getenv("S3_REGION", "us-east-1"),
        use_ssl=parsed.scheme == "https",
        config=Config(signature_version="s3v4", s3={"addressing_style": "path"}),
    )



def create_download_url(key: str, expires_in: int = 300) -> str:
    """Create a short-lived URL for a previously stored project artifact."""
    if not key.startswith("projects/") or ".." in key.split("/"):
        raise ValueError("Invalid artifact key")
    endpoint = os.getenv("S3_PUBLIC_ENDPOINT", "").strip() or os.getenv("S3_ENDPOINT", "http://minio:9000")
    parsed = urlparse(endpoint)
    signing_client = boto3.client(
        "s3",
        endpoint_url=endpoint,
        aws_access_key_id=os.getenv("S3_ACCESS_KEY", "minio"),
        aws_secret_access_key=os.getenv("S3_SECRET_KEY", ""),
        region_name=os.getenv("S3_REGION", "us-east-1"),
        use_ssl=parsed.scheme == "https",
        config=Config(signature_version="s3v4", s3={"addressing_style": "path"}),
    )
    return signing_client.generate_presigned_url(
        "get_object",
        Params={"Bucket": os.getenv("S3_BUCKET", "nexora-dev"), "Key": key},
        ExpiresIn=max(60, min(expires_in, 600)),
    )


def upload_artifacts(job_id: str, paths: list[Path]) -> list[dict[str, str]]:
    bucket = os.getenv("S3_BUCKET", "nexora-dev")
    client = _client()
    try:
        client.head_bucket(Bucket=bucket)
    except ClientError:
        client.create_bucket(Bucket=bucket)
    result = []
    for path in paths:
        key = f"projects/{job_id}/{path.name}"
        client.upload_file(str(path), bucket, key, ExtraArgs={"ContentType": _content_type(path)})
        public_endpoint = os.getenv("S3_PUBLIC_ENDPOINT", "").strip()
        signing_client = client
        if public_endpoint:
            parsed = urlparse(public_endpoint)
            signing_client = boto3.client(
                "s3", endpoint_url=public_endpoint,
                aws_access_key_id=os.getenv("S3_ACCESS_KEY", "minio"),
                aws_secret_access_key=os.getenv("S3_SECRET_KEY", ""),
                region_name=os.getenv("S3_REGION", "us-east-1"),
                use_ssl=parsed.scheme == "https",
                config=Config(signature_version="s3v4", s3={"addressing_style": "path"}),
            )
        url = signing_client.generate_presigned_url(
            "get_object", Params={"Bucket": bucket, "Key": key}, ExpiresIn=3600
        )
        result.append({"name": path.name, "key": key, "downloadUrl": url})
    return result


def _content_type(path: Path) -> str:
    return {
        ".docx": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        ".pptx": "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        ".xlsx": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        ".pdf": "application/pdf",
        ".zip": "application/zip",
    }.get(path.suffix.lower(), "application/octet-stream")
