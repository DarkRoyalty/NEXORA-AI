import asyncio
import json
import os
import tempfile
from contextlib import asynccontextmanager, suppress
from pathlib import Path

import redis
from fastapi import FastAPI

from app.ai_gateway import AIGateway, AISettings, provider_status
from app.artifact_store import upload_artifacts
from app.generation_pipeline import generate_artifacts

REDIS_URL = os.getenv("REDIS_URL", "redis://localhost:6379/0")
QUEUE_KEY = "nexora:jobs"
redis_client = redis.Redis.from_url(REDIS_URL, decode_responses=True)

SYSTEM_PROMPT = """You are NEXORA AI, a professional office-document author.
Return only a JSON object with keys: title (string), summary (string),
sections (array of {heading:string, body:array of paragraph strings}),
slides (array of {title:string, bullets:array of strings, notes:string}),
sheets (array of {name:string, rows:array of arrays of cell values}).
Create accurate, coherent, useful material based on the user's brief. Never invent
sources, DOI identifiers, quotations, statistics, or citations. If research evidence
is not supplied, clearly qualify uncertain claims and do not fabricate references.
Populate sections for reports, slides for presentations, and sheets for spreadsheets.
Keep the response valid JSON and do not include markdown fences."""


def process_project_message(raw_payload: str) -> tuple[str, str, str]:
    """Validate a queued request and report honest readiness state."""
    payload = json.loads(raw_payload)
    job_id = payload["id"]
    if not payload.get("description") or not payload.get("formats"):
        raise ValueError("Project description and output formats are required")
    settings = AISettings.from_env()
    if not settings.configured:
        return job_id, "awaiting_provider", "Request validated. AI generation provider is not configured yet."
    return job_id, "ready_to_generate", "Request validated. Starting AI content generation."


async def process_and_generate(raw_payload: str) -> None:
    payload = json.loads(raw_payload)
    job_id, status, message = process_project_message(raw_payload)
    if status == "awaiting_provider":
        await asyncio.to_thread(
            redis_client.hset, f"nexora:job:{job_id}",
            mapping={"status": status, "message": message},
        )
        return

    await asyncio.to_thread(
        redis_client.hset, f"nexora:job:{job_id}",
        mapping={"status": "generating_content", "message": "AI is preparing structured document content."},
    )
    gateway = AIGateway()
    prompt = (
        f"Project name: {payload.get('name', 'NEXORA project')}\n"
        f"Requested output formats: {', '.join(payload['formats'])}\n"
        f"User brief:\n{payload['description']}"
    )
    content = await gateway.generate_json(system=SYSTEM_PROMPT, prompt=prompt)

    await asyncio.to_thread(
        redis_client.hset, f"nexora:job:{job_id}",
        mapping={"status": "creating_files", "message": "Creating editable office files."},
    )
    with tempfile.TemporaryDirectory(prefix=f"nexora-{job_id}-") as temp:
        output_dir = Path(temp)
        paths = await asyncio.to_thread(
            generate_artifacts,
            content=content,
            formats=payload["formats"],
            project_name=payload.get("name", "NEXORA project"),
            output_dir=output_dir,
        )
        if not paths:
            raise RuntimeError("No output files were generated")
        artifacts = await asyncio.to_thread(upload_artifacts, job_id, paths)

    await asyncio.to_thread(
        redis_client.hset, f"nexora:job:{job_id}",
        mapping={
            "status": "completed",
            "message": "Documents generated and stored. Download links expire after one hour.",
            "artifacts": json.dumps(artifacts, ensure_ascii=False),
        },
    )


async def queue_worker() -> None:
    while True:
        try:
            item = await asyncio.to_thread(redis_client.brpop, QUEUE_KEY, 5)
            if not item:
                continue
            _, raw_payload = item
            try:
                await process_and_generate(raw_payload)
            except Exception as exc:
                try:
                    payload = json.loads(raw_payload)
                    job_id = payload.get("id")
                    if job_id:
                        await asyncio.to_thread(
                            redis_client.hset,
                            f"nexora:job:{job_id}",
                            mapping={"status": "failed", "message": "Generation failed. Please retry or contact support."},
                        )
                except Exception:
                    pass
        except asyncio.CancelledError:
            raise
        except Exception:
            await asyncio.sleep(2)


@asynccontextmanager
async def lifespan(_: FastAPI):
    task = asyncio.create_task(queue_worker())
    try:
        yield
    finally:
        task.cancel()
        with suppress(asyncio.CancelledError):
            await task


app = FastAPI(title="NEXORA Workers", version="0.3.0", lifespan=lifespan)


@app.get("/health")
def health():
    try:
        redis_client.ping()
        queue_status = "ok"
    except redis.RedisError:
        queue_status = "unavailable"
    return {
        "status": "ok",
        "service": "nexora-workers",
        "queue": queue_status,
        "ai": provider_status(),
    }
