"""Server-side AI provider gateway.

Secrets are read only from the worker environment. No provider credentials belong
in the Android application or API responses.
"""
from __future__ import annotations

import json
import os
from dataclasses import dataclass

import httpx


class ProviderNotConfigured(RuntimeError):
    """Raised when an AI provider has not been configured by the operator."""


class ProviderResponseError(RuntimeError):
    """Raised when the provider returns an unusable response."""


class ProviderOutputLimitError(ProviderResponseError):
    """Raised when the provider reports that its completion was truncated."""


@dataclass(frozen=True)
class AISettings:
    provider: str
    base_url: str
    model: str
    api_key: str
    max_output_tokens: int = 8192
    output_token_parameter: str = "max_tokens"
    timeout_seconds: int = 90

    @classmethod
    def from_env(cls) -> "AISettings":
        raw_output_limit = os.getenv("AI_MAX_OUTPUT_TOKENS", "8192").strip()
        try:
            max_output_tokens = int(raw_output_limit)
        except ValueError as exc:
            raise ValueError("AI_MAX_OUTPUT_TOKENS must be an integer") from exc
        if not 256 <= max_output_tokens <= 32_768:
            raise ValueError("AI_MAX_OUTPUT_TOKENS must be between 256 and 32768")
        output_token_parameter = os.getenv("AI_OUTPUT_TOKEN_PARAMETER", "max_tokens").strip()
        if output_token_parameter not in ("max_tokens", "max_completion_tokens"):
            raise ValueError("AI_OUTPUT_TOKEN_PARAMETER must be max_tokens or max_completion_tokens")
        raw_timeout = os.getenv("AI_TIMEOUT_SECONDS", "90").strip()
        try:
            timeout_seconds = int(raw_timeout)
        except ValueError as exc:
            raise ValueError("AI_TIMEOUT_SECONDS must be an integer") from exc
        if not 10 <= timeout_seconds <= 300:
            raise ValueError("AI_TIMEOUT_SECONDS must be between 10 and 300")
        return cls(
            provider=os.getenv("AI_PROVIDER", "none").strip().lower(),
            base_url=os.getenv("AI_BASE_URL", "").strip().rstrip("/"),
            model=os.getenv("AI_MODEL", "").strip(),
            api_key=os.getenv("AI_API_KEY", "").strip(),
            max_output_tokens=max_output_tokens,
            output_token_parameter=output_token_parameter,
            timeout_seconds=timeout_seconds,
        )

    @property
    def configured(self) -> bool:
        return (
            self.provider == "openai_compatible"
            and bool(self.base_url)
            and bool(self.model)
            and bool(self.api_key)
        )


class AIGateway:
    """Small OpenAI-compatible chat-completions adapter.

    The base URL is operator-controlled configuration, never user input.
    An optional transport allows deterministic tests without live network calls.
    """

    def __init__(
        self,
        settings: AISettings | None = None,
        transport: httpx.AsyncBaseTransport | None = None,
    ) -> None:
        self.settings = settings or AISettings.from_env()
        self.transport = transport
        self.last_usage: dict[str, int] | None = None

    @staticmethod
    def _normalize_usage(value: object) -> dict[str, int] | None:
        if not isinstance(value, dict):
            return None
        aliases = {
            "prompt_tokens": ("prompt_tokens", "input_tokens"),
            "completion_tokens": ("completion_tokens", "output_tokens"),
            "total_tokens": ("total_tokens",),
        }
        normalized: dict[str, int] = {}
        for target, keys in aliases.items():
            raw = next((value[key] for key in keys if key in value), None)
            if isinstance(raw, bool) or not isinstance(raw, int) or raw < 0 or raw > 100_000_000:
                continue
            normalized[target] = raw
        if "total_tokens" not in normalized and (
            "prompt_tokens" in normalized or "completion_tokens" in normalized
        ):
            normalized["total_tokens"] = normalized.get("prompt_tokens", 0) + normalized.get("completion_tokens", 0)
        return normalized or None

    @property
    def available(self) -> bool:
        return self.settings.configured

    async def generate_json(self, *, system: str, prompt: str) -> dict:
        if not self.available:
            raise ProviderNotConfigured(
                "AI provider is unavailable. Configure AI_PROVIDER, AI_BASE_URL, "
                "AI_MODEL and AI_API_KEY on the worker."
            )

        url = f"{self.settings.base_url}/chat/completions"
        headers = {
            "Authorization": f"Bearer {self.settings.api_key}",
            "Content-Type": "application/json",
        }
        body = {
            "model": self.settings.model,
            "messages": [
                {"role": "system", "content": system},
                {"role": "user", "content": prompt},
            ],
            "response_format": {"type": "json_object"},
            "temperature": 0.3,
            self.settings.output_token_parameter: self.settings.max_output_tokens,
        }
        self.last_usage = None
        timeout_seconds = self.settings.timeout_seconds
        async with httpx.AsyncClient(
            timeout=httpx.Timeout(float(timeout_seconds), connect=min(10.0, float(timeout_seconds))),
            transport=self.transport,
        ) as client:
            response = await client.post(url, headers=headers, json=body)
            response.raise_for_status()

        try:
            response_data = response.json()
            self.last_usage = self._normalize_usage(response_data.get("usage")) if isinstance(response_data, dict) else None
            choice = response_data["choices"][0]
            finish_reason = choice.get("finish_reason")
            if finish_reason in ("length", "max_tokens", "max_output_tokens"):
                raise ProviderOutputLimitError(
                    "AI provider stopped generation at the configured output-token limit"
                )
            content = choice["message"]["content"]
            result = json.loads(content)
        except ProviderOutputLimitError:
            raise
        except (KeyError, IndexError, TypeError, ValueError) as exc:
            raise ProviderResponseError("AI provider returned invalid JSON content") from exc

        if not isinstance(result, dict):
            raise ProviderResponseError("AI provider response must be a JSON object")
        return result


def provider_status(settings: AISettings | None = None) -> dict[str, str | bool]:
    current = settings or AISettings.from_env()
    return {
        "provider": current.provider,
        "configured": current.configured,
        "status": "ready" if current.configured else "not_configured",
    }
