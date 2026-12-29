from pathlib import Path
from io import BytesIO
import hashlib

import pytest
from botocore.exceptions import ClientError

from app import artifact_store


class FakeS3:
    def __init__(self, *, missing_bucket=False, fail_on_upload=None):
        self.missing_bucket = missing_bucket
        self.fail_on_upload = fail_on_upload
        self.created_buckets = []
        self.uploads = []
        self.deleted = []
        self.presigned = []
        self.object_sizes = {}
        self.object_data = {}
        self.corrupt_size_for = None
        self.corrupt_content_for = None

    def head_bucket(self, *, Bucket):
        if self.missing_bucket:
            raise ClientError({"Error": {"Code": "404", "Message": "missing"}}, "HeadBucket")

    def create_bucket(self, *, Bucket):
        self.created_buckets.append(Bucket)

    def upload_file(self, filename, bucket, key, *, ExtraArgs):
        self.uploads.append((filename, bucket, key, ExtraArgs))
        if key == self.fail_on_upload:
            raise RuntimeError("simulated storage failure")
        self.object_sizes[(bucket, key)] = Path(filename).stat().st_size
        self.object_data[(bucket, key)] = Path(filename).read_bytes()

    def head_object(self, *, Bucket, Key):
        size = self.object_sizes[(Bucket, Key)]
        if Key == self.corrupt_size_for:
            size += 1
        return {"ContentLength": size}

    def get_object(self, *, Bucket, Key):
        data = self.object_data[(Bucket, Key)]
        if Key == self.corrupt_content_for:
            data = (b"X" + data[1:]) if data else b"X"
        return {"Body": BytesIO(data), "ContentLength": len(data), "ContentType": "application/pdf"}

    def delete_object(self, *, Bucket, Key):
        self.deleted.append((Bucket, Key))

    def generate_presigned_url(self, operation, *, Params, ExpiresIn):
        value = (operation, Params, ExpiresIn)
        self.presigned.append(value)
        return "https://storage.example/signed"


def test_upload_artifacts_uses_expected_bucket_keys_and_content_types(tmp_path, monkeypatch):
    first = tmp_path / "report.docx"
    second = tmp_path / "slides.pptx"
    first.write_bytes(b"docx")
    second.write_bytes(b"pptx")
    client = FakeS3(missing_bucket=True)
    monkeypatch.setattr(artifact_store, "_client", lambda: client)
    monkeypatch.setenv("S3_BUCKET", "nexora-test")

    result = artifact_store.upload_artifacts("job-123", [first, second])

    assert result == [
        {"name": "report.docx", "key": "projects/job-123/report.docx"},
        {"name": "slides.pptx", "key": "projects/job-123/slides.pptx"},
    ]
    assert client.created_buckets == ["nexora-test"]
    assert client.uploads[0][3]["ContentType"] == "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    assert client.uploads[1][3]["ContentType"] == "application/vnd.openxmlformats-officedocument.presentationml.presentation"


def test_upload_artifacts_rolls_back_partial_uploads(tmp_path, monkeypatch):
    first = tmp_path / "report.pdf"
    second = tmp_path / "broken.xlsx"
    first.write_bytes(b"pdf")
    second.write_bytes(b"xlsx")
    client = FakeS3(fail_on_upload="projects/job-rollback/broken.xlsx")
    monkeypatch.setattr(artifact_store, "_client", lambda: client)

    with pytest.raises(RuntimeError, match="simulated storage failure"):
        artifact_store.upload_artifacts("job-rollback", [first, second])

    assert client.deleted == [("nexora-dev", "projects/job-rollback/report.pdf")]


@pytest.mark.parametrize("job_id", ["../outside", "a/b", "..", "", "contains\\slash", "x" * 129])
def test_upload_artifacts_rejects_unsafe_job_ids(tmp_path, monkeypatch, job_id):
    monkeypatch.setattr(artifact_store, "_client", lambda: pytest.fail("storage client must not be created"))
    with pytest.raises(ValueError, match="job id"):
        artifact_store.upload_artifacts(job_id, [tmp_path / "unused.pdf"])


def test_upload_artifacts_rejects_missing_files_before_storage(tmp_path, monkeypatch):
    monkeypatch.setattr(artifact_store, "_client", lambda: pytest.fail("storage client must not be created"))
    with pytest.raises(ValueError, match="artifact file"):
        artifact_store.upload_artifacts("job-valid", [tmp_path / "missing.pdf"])


@pytest.mark.parametrize("key", [
    "../outside",
    "projects/../report.pdf",
    "projects/job/subdir/report.pdf",
    "projects/job\\\\report.pdf",
    "projects//report.pdf",
])
def test_create_download_url_rejects_unsafe_keys(monkeypatch, key):
    monkeypatch.setattr(artifact_store.boto3, "client", lambda **kwargs: pytest.fail("signing client must not be created"))
    with pytest.raises(ValueError, match="artifact key"):
        artifact_store.create_download_url(key)


def test_create_download_url_uses_public_endpoint_and_clamps_expiry(monkeypatch):
    client = FakeS3()
    calls = []

    def fake_client(service, **kwargs):
        calls.append((service, kwargs))
        return client

    monkeypatch.setattr(artifact_store.boto3, "client", fake_client)
    monkeypatch.setenv("S3_PUBLIC_ENDPOINT", "https://downloads.example")
    monkeypatch.setenv("S3_BUCKET", "nexora-prod")

    result = artifact_store.create_download_url("projects/job-123/report.pdf", 900)

    assert result == "https://storage.example/signed"
    assert calls[0][1]["endpoint_url"] == "https://downloads.example"
    assert client.presigned == [(
        "get_object",
        {"Bucket": "nexora-prod", "Key": "projects/job-123/report.pdf"},
        600,
    )]


@pytest.mark.parametrize("expiry", [True, 1.5, "300", None])
def test_create_download_url_rejects_non_integer_expiry(monkeypatch, expiry):
    monkeypatch.setattr(artifact_store.boto3, "client", lambda **kwargs: pytest.fail("signing client must not be created"))
    with pytest.raises(ValueError, match="expiry"):
        artifact_store.create_download_url("projects/job-123/report.pdf", expiry)


def test_upload_artifacts_rolls_back_when_storage_integrity_check_fails(tmp_path, monkeypatch):
    first = tmp_path / "report.pdf"
    first.write_bytes(b"valid-pdf")
    client = FakeS3()
    client.corrupt_size_for = "projects/job-integrity/report.pdf"
    monkeypatch.setattr(artifact_store, "_client", lambda: client)

    with pytest.raises(RuntimeError, match="integrity check failed"):
        artifact_store.upload_artifacts("job-integrity", [first])

    assert client.deleted == [("nexora-dev", "projects/job-integrity/report.pdf")]


def test_delete_artifacts_removes_only_validated_project_objects(monkeypatch):
    client = FakeS3()
    monkeypatch.setattr(artifact_store, "_client", lambda: client)
    monkeypatch.setenv("S3_BUCKET", "nexora-test")

    artifact_store.delete_artifacts([
        {"name": "report.pdf", "key": "projects/job-cleanup/report.pdf"},
        {"name": "slides.pptx", "key": "projects/job-cleanup/slides.pptx"},
    ])

    assert client.deleted == [
        ("nexora-test", "projects/job-cleanup/report.pdf"),
        ("nexora-test", "projects/job-cleanup/slides.pptx"),
    ]


def test_delete_artifacts_rejects_unsafe_keys_before_storage(monkeypatch):
    monkeypatch.setattr(artifact_store, "_client", lambda: pytest.fail("storage client must not be created"))
    with pytest.raises(ValueError, match="artifact key"):
        artifact_store.delete_artifacts([{"key": "projects/../outside.pdf"}])


def test_upload_artifacts_rolls_back_when_remote_sha256_mismatches(tmp_path, monkeypatch):
    first = tmp_path / "report.pdf"
    first.write_bytes(b"valid-pdf")
    client = FakeS3()
    client.corrupt_content_for = "projects/job-sha/report.pdf"
    monkeypatch.setattr(artifact_store, "_client", lambda: client)

    with pytest.raises(RuntimeError, match="SHA-256 verification failed"):
        artifact_store.upload_artifacts("job-sha", [first])

    assert client.deleted == [("nexora-dev", "projects/job-sha/report.pdf")]


def test_verify_artifact_integrity_accepts_matching_manifest(tmp_path, monkeypatch):
    payload = b"verified artifact bytes"
    key = "projects/job-verify/report.pdf"
    client = FakeS3()
    client.object_sizes[("nexora-dev", key)] = len(payload)
    client.object_data[("nexora-dev", key)] = payload
    monkeypatch.setattr(artifact_store, "_client", lambda: client)

    artifact_store.verify_artifact_integrity(key, len(payload), hashlib.sha256(payload).hexdigest())


def test_verify_artifact_integrity_rejects_size_mismatch(monkeypatch):
    payload = b"verified artifact bytes"
    key = "projects/job-verify-size/report.pdf"
    client = FakeS3()
    client.object_sizes[("nexora-dev", key)] = len(payload)
    client.object_data[("nexora-dev", key)] = payload
    client.corrupt_size_for = key
    monkeypatch.setattr(artifact_store, "_client", lambda: client)

    with pytest.raises(RuntimeError, match="size does not match"):
        artifact_store.verify_artifact_integrity(key, len(payload), hashlib.sha256(payload).hexdigest())


def test_verify_artifact_integrity_rejects_sha256_mismatch(monkeypatch):
    payload = b"verified artifact bytes"
    key = "projects/job-verify-sha/report.pdf"
    client = FakeS3()
    client.object_sizes[("nexora-dev", key)] = len(payload)
    client.object_data[("nexora-dev", key)] = payload
    client.corrupt_content_for = key
    monkeypatch.setattr(artifact_store, "_client", lambda: client)

    with pytest.raises(RuntimeError, match="SHA-256 does not match"):
        artifact_store.verify_artifact_integrity(key, len(payload), hashlib.sha256(payload).hexdigest())


def test_verify_artifact_integrity_rejects_invalid_manifest_before_storage(monkeypatch):
    monkeypatch.setattr(artifact_store, "_client", lambda: pytest.fail("storage client must not be created"))

    with pytest.raises(ValueError, match="SHA-256"):
        artifact_store.verify_artifact_integrity("projects/job-verify/report.pdf", 10, "invalid")



def test_prepare_verified_artifact_download_returns_verified_rewindable_file(monkeypatch):
    payload = b"streamed artifact bytes"
    key = "projects/job-stream/report.pdf"
    client = FakeS3()
    client.object_data[("nexora-dev", key)] = payload
    monkeypatch.setattr(artifact_store, "_client", lambda: client)

    staged, content_type = artifact_store.prepare_verified_artifact_download(
        key, len(payload), hashlib.sha256(payload).hexdigest()
    )
    try:
        assert staged.read() == payload
        assert content_type == "application/pdf"
    finally:
        staged.close()


def test_prepare_verified_artifact_download_rejects_corruption(monkeypatch):
    payload = b"expected bytes"
    key = "projects/job-stream-corrupt/report.pdf"
    client = FakeS3()
    client.object_data[("nexora-dev", key)] = payload
    client.corrupt_content_for = key
    monkeypatch.setattr(artifact_store, "_client", lambda: client)

    with pytest.raises(RuntimeError, match="SHA-256"):
        artifact_store.prepare_verified_artifact_download(
            key, len(payload), hashlib.sha256(payload).hexdigest()
        )


def test_prepare_verified_artifact_download_enforces_size_before_storage(monkeypatch):
    monkeypatch.setattr(artifact_store, "_client", lambda: pytest.fail("storage client must not be created"))

    with pytest.raises(ValueError, match="streaming download limit"):
        artifact_store.prepare_verified_artifact_download(
            "projects/job-stream-limit/report.pdf", 101, "a" * 64, max_size_bytes=100
        )
