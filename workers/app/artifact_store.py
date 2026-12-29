"""S3-compatible artifact storage; download links are minted on demand by the API."""
from __future__ import annotations

import os
import re
import hashlib
import tempfile
import mimetypes
from contextlib import suppress
from pathlib import Path
from urllib.parse import urlparse

import boto3
from botocore.client import Config
from botocore.exceptions import ClientError


_JOB_ID = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]{0,127}\Z")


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


def validate_artifact_key(key: str) -> None:
    parts = key.split("/")
    if (
        len(parts) != 3
        or parts[0] != "projects"
        or any(not part or part in (".", "..") or "\\\\" in part for part in parts)
    ):
        raise ValueError("Invalid artifact key")



def verify_artifact_integrity(key: str, expected_size_bytes: int, expected_sha256: str) -> None:
    """Verify a stored object against its persisted manifest before issuing a download URL."""
    validate_artifact_key(key)
    if isinstance(expected_size_bytes, bool) or not isinstance(expected_size_bytes, int) or expected_size_bytes < 0:
        raise ValueError("Invalid expected artifact size")
    if not isinstance(expected_sha256, str) or not re.fullmatch(r"[0-9a-f]{64}", expected_sha256):
        raise ValueError("Invalid expected artifact SHA-256")

    bucket = os.getenv("S3_BUCKET", "nexora-dev")
    client = _client()
    stored = client.head_object(Bucket=bucket, Key=key)
    if stored.get("ContentLength") != expected_size_bytes:
        raise RuntimeError("Stored artifact size does not match manifest")

    remote = client.get_object(Bucket=bucket, Key=key)
    digest = hashlib.sha256()
    total_bytes = 0
    body = remote["Body"]
    try:
        for chunk in iter(lambda: body.read(1024 * 1024), b""):
            total_bytes += len(chunk)
            digest.update(chunk)
    finally:
        body.close()

    if total_bytes != expected_size_bytes or digest.hexdigest() != expected_sha256:
        raise RuntimeError("Stored artifact SHA-256 does not match manifest")


def prepare_verified_artifact_download(
    key: str,
    expected_size_bytes: int,
    expected_sha256: str,
    *,
    max_size_bytes: int = 100 * 1024 * 1024,
):
    """Spool one verified object to a bounded temporary file before serving it."""
    validate_artifact_key(key)
    if isinstance(expected_size_bytes, bool) or not isinstance(expected_size_bytes, int) or expected_size_bytes < 0:
        raise ValueError("Invalid expected artifact size")
    if expected_size_bytes > max_size_bytes:
        raise ValueError("Artifact exceeds the streaming download limit")
    if not isinstance(expected_sha256, str) or not re.fullmatch(r"[0-9a-f]{64}", expected_sha256):
        raise ValueError("Invalid expected artifact SHA-256")

    response = _client().get_object(Bucket=os.getenv("S3_BUCKET", "nexora-dev"), Key=key)
    body = response["Body"]
    staged = tempfile.TemporaryFile(mode="w+b")
    digest = hashlib.sha256()
    total_bytes = 0
    try:
        if response.get("ContentLength") != expected_size_bytes:
            raise RuntimeError("Stored artifact size does not match manifest")
        for chunk in iter(lambda: body.read(1024 * 1024), b""):
            total_bytes += len(chunk)
            if total_bytes > expected_size_bytes or total_bytes > max_size_bytes:
                raise RuntimeError("Stored artifact exceeds its manifest size")
            digest.update(chunk)
            staged.write(chunk)
        if total_bytes != expected_size_bytes or digest.hexdigest() != expected_sha256:
            raise RuntimeError("Stored artifact SHA-256 does not match manifest")
        staged.seek(0)
        content_type = response.get("ContentType") or mimetypes.guess_type(key)[0] or "application/octet-stream"
        return staged, content_type
    except Exception:
        staged.close()
        raise
    finally:
        body.close()


def create_download_url(key: str, expires_in: int = 300) -> str:
    """Create a short-lived URL for a previously stored project artifact."""
    validate_artifact_key(key)
    if isinstance(expires_in, bool) or not isinstance(expires_in, int):
        raise ValueError("Invalid download URL expiry")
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
    """Upload a complete artifact set, rolling back partial uploads on failure."""
    if not isinstance(job_id, str) or not _JOB_ID.fullmatch(job_id) or job_id in (".", ".."):
        raise ValueError("Invalid artifact job id")
    if not paths:
        return []

    for path in paths:
        if not isinstance(path, Path) or not path.is_file() or path.name in ("", ".", "..") or "\\\\" in path.name:
            raise ValueError("Invalid artifact file")

    bucket = os.getenv("S3_BUCKET", "nexora-dev")
    client = _client()
    try:
        client.head_bucket(Bucket=bucket)
    except ClientError as exc:
        code = str(exc.response.get("Error", {}).get("Code", ""))
        if code not in ("404", "NoSuchBucket", "NotFound"):
            raise
        client.create_bucket(Bucket=bucket)

    result: list[dict[str, str]] = []
    try:
        for path in paths:
            key = f"projects/{job_id}/{path.name}"
            client.upload_file(str(path), bucket, key, ExtraArgs={"ContentType": _content_type(path)})
            result.append({"name": path.name, "key": key})
            stored = client.head_object(Bucket=bucket, Key=key)
            if stored.get("ContentLength") != path.stat().st_size:
                raise RuntimeError(f"Stored artifact integrity check failed: {path.name}")
            remote = client.get_object(Bucket=bucket, Key=key)
            remote_digest = hashlib.sha256()
            body = remote["Body"]
            try:
                for chunk in iter(lambda: body.read(1024 * 1024), b""):
                    remote_digest.update(chunk)
            finally:
                body.close()
            local_digest = hashlib.sha256()
            with path.open("rb") as stream:
                for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                    local_digest.update(chunk)
            if remote_digest.digest() != local_digest.digest():
                raise RuntimeError(f"Stored artifact SHA-256 verification failed: {path.name}")
    except Exception:
        for artifact in result:
            with suppress(Exception):
                client.delete_object(Bucket=bucket, Key=artifact["key"])
        raise
    return result


def delete_artifacts(artifacts: list[dict[str, str]]) -> None:
    """Delete a previously uploaded artifact set after metadata commit failure."""
    if not artifacts:
        return
    for artifact in artifacts:
        if not isinstance(artifact, dict) or not isinstance(artifact.get("key"), str):
            raise ValueError("Invalid artifact metadata")
        validate_artifact_key(artifact["key"])
    client = _client()
    bucket = os.getenv("S3_BUCKET", "nexora-dev")
    for artifact in artifacts:
        client.delete_object(Bucket=bucket, Key=artifact["key"])


def _content_type(path: Path) -> str:
    return {
        ".docx": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        ".pptx": "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        ".xlsx": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        ".pdf": "application/pdf",
        ".zip": "application/zip",
    }.get(path.suffix.lower(), "application/octet-stream")
