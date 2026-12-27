import asyncio
import json
import os
from contextlib import asynccontextmanager, suppress

import redis
from fastapi import FastAPI

from app.ai_gateway import AISettings, provider_status

REDIS_URL = os.getenv("REDIS_URL", "redis://localhost:6379/0")
QUEUE_KEY = "nexora:jobs"
redis_client = redis.Redis.from_url(REDIS_URL, decode_responses=True)


def process_project_message(raw_payload: str) -> tuple[str, str, str]:
    """Validate a queued request and expose the next honest pipeline state.

    Actual model generation is deliberately not simulated. The job remains
    awaiting_provider until an AI provider and generation pipeline are configured.
    """
    payload = json.loads(raw_payload)
    job_id = payload["id"]
    if not payload.get("description") or not payload.get("formats"):
        raise ValueError("Project description and output formats are required")
    settings = AISettings.from_env()
    if not settings.configured:
        return job_id, "awaiting_provider", "Request validated. AI generation provider is not configured yet."
    return job_id, "awaiting_pipeline", "AI provider is configured. Document generation and artifact delivery are not connected yet."


async def queue_worker() -> None:
    while True:
        try:
            item = await asyncio.to_thread(redis_client.brpop, QUEUE_KEY, 5)
            if not item:
                continue
            _, raw_payload = item
            try:
                job_id, status, message = process_project_message(raw_payload)
                await asyncio.to_thread(
                    redis_client.hset,
                    f"nexora:job:{job_id}",
                    mapping={"status": status, "message": message},
                )
            except Exception as exc:
                try:
                    payload = json.loads(raw_payload)
                    job_id = payload.get("id")
                    if job_id:
                        await asyncio.to_thread(
                            redis_client.hset,
                            f"nexora:job:{job_id}",
                            mapping={"status": "failed", "message": f"Request validation failed: {exc}"},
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


app = FastAPI(title="NEXORA Workers", version="0.2.0", lifespan=lifespan)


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
