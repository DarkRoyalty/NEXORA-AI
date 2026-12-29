import asyncio
import json

import httpx
import pytest

from app.ai_gateway import (
    AISettings,
    AIGateway,
    ProviderNotConfigured,
    ProviderResponseError,
    ProviderOutputLimitError,
    provider_status,
)


def configured_settings() -> AISettings:
    return AISettings(
        provider="openai_compatible",
        base_url="https://provider.example/v1",
        model="test-model",
        api_key="test-secret",
    )


def test_provider_is_disabled_by_default():
    settings = AISettings(provider="none", base_url="", model="", api_key="")
    assert not AIGateway(settings).available
    assert provider_status(settings) == {
        "provider": "none",
        "configured": False,
        "status": "not_configured",
    }


def test_openai_compatible_provider_requires_all_server_settings():
    settings = AISettings(
        provider="openai_compatible",
        base_url="https://provider.example/v1",
        model="model-name",
        api_key="",
    )
    assert not AIGateway(settings).available


def test_gateway_does_not_fake_generation_when_unconfigured():
    gateway = AIGateway(AISettings(provider="none", base_url="", model="", api_key=""))

    async def call_gateway():
        await gateway.generate_json(system="Return JSON", prompt="Create a document")

    with pytest.raises(ProviderNotConfigured):
        asyncio.run(call_gateway())


def test_generate_json_sends_expected_request_and_parses_object():
    seen = {}

    def handler(request: httpx.Request) -> httpx.Response:
        seen["url"] = str(request.url)
        seen["authorization"] = request.headers.get("Authorization")
        seen["body"] = json.loads(request.content)
        return httpx.Response(
            200,
            json={
                "choices": [
                    {"message": {"content": json.dumps({"title": "Quarterly plan"})}}
                ]
            },
        )

    gateway = AIGateway(
        configured_settings(),
        transport=httpx.MockTransport(handler),
    )
    result = asyncio.run(
        gateway.generate_json(system="Return JSON.", prompt="Create a plan.")
    )

    assert result == {"title": "Quarterly plan"}
    assert seen["url"] == "https://provider.example/v1/chat/completions"
    assert seen["authorization"] == "Bearer test-secret"
    assert seen["body"]["model"] == "test-model"
    assert seen["body"]["response_format"] == {"type": "json_object"}
    assert seen["body"]["max_tokens"] == 8192


def test_generate_json_rejects_invalid_provider_content():
    def handler(_: httpx.Request) -> httpx.Response:
        return httpx.Response(
            200,
            json={"choices": [{"message": {"content": "not valid json"}}]},
        )

    gateway = AIGateway(
        configured_settings(),
        transport=httpx.MockTransport(handler),
    )

    with pytest.raises(ProviderResponseError):
        asyncio.run(gateway.generate_json(system="Return JSON.", prompt="Create a plan."))


def test_provider_health_does_not_expose_api_key():
    status = provider_status(configured_settings())

    assert status == {
        "provider": "openai_compatible",
        "configured": True,
        "status": "ready",
    }
    assert "test-secret" not in json.dumps(status)



def test_output_token_limit_is_configurable_and_bounded(monkeypatch):
    monkeypatch.setenv("AI_MAX_OUTPUT_TOKENS", "4096")
    assert AISettings.from_env().max_output_tokens == 4096

    monkeypatch.setenv("AI_MAX_OUTPUT_TOKENS", "255")
    with pytest.raises(ValueError, match="between 256 and 32768"):
        AISettings.from_env()

    monkeypatch.setenv("AI_MAX_OUTPUT_TOKENS", "not-a-number")
    with pytest.raises(ValueError, match="must be an integer"):
        AISettings.from_env()



def test_output_token_parameter_can_be_selected_explicitly(monkeypatch):
    monkeypatch.setenv("AI_PROVIDER", "openai_compatible")
    monkeypatch.setenv("AI_BASE_URL", "https://provider.example/v1")
    monkeypatch.setenv("AI_MODEL", "test-model")
    monkeypatch.setenv("AI_API_KEY", "test-secret")
    monkeypatch.setenv("AI_OUTPUT_TOKEN_PARAMETER", "max_completion_tokens")
    settings = AISettings.from_env()
    assert settings.output_token_parameter == "max_completion_tokens"

    seen = {}

    def handler(request: httpx.Request) -> httpx.Response:
        seen["body"] = json.loads(request.content)
        return httpx.Response(200, json={
            "choices": [{"message": {"content": '{"title":"T"}'}}]
        })

    gateway = AIGateway(settings, transport=httpx.MockTransport(handler))
    assert asyncio.run(gateway.generate_json(system="s", prompt="p")) == {"title": "T"}
    assert seen["body"]["max_completion_tokens"] == settings.max_output_tokens
    assert "max_tokens" not in seen["body"]


def test_output_token_parameter_rejects_unknown_values(monkeypatch):
    monkeypatch.setenv("AI_OUTPUT_TOKEN_PARAMETER", "max_new_tokens")
    with pytest.raises(ValueError, match="must be max_tokens or max_completion_tokens"):
        AISettings.from_env()


def test_timeout_configuration_is_bounded(monkeypatch):
    monkeypatch.setenv("AI_TIMEOUT_SECONDS", "120")
    assert AISettings.from_env().timeout_seconds == 120
    monkeypatch.setenv("AI_TIMEOUT_SECONDS", "9")
    with pytest.raises(ValueError, match="between 10 and 300"):
        AISettings.from_env()


@pytest.mark.parametrize("finish_reason", ["length", "max_tokens", "max_output_tokens"])
def test_gateway_rejects_truncated_provider_output_and_keeps_usage(finish_reason):
    def handler(_: httpx.Request) -> httpx.Response:
        return httpx.Response(200, json={
            "choices": [{
                "finish_reason": finish_reason,
                "message": {"content": '{"title":"incomplete"'},
            }],
            "usage": {"prompt_tokens": 40, "completion_tokens": 8192, "total_tokens": 8232},
        })

    gateway = AIGateway(configured_settings(), transport=httpx.MockTransport(handler))
    with pytest.raises(ProviderOutputLimitError):
        asyncio.run(gateway.generate_json(system="s", prompt="p"))
    assert gateway.last_usage == {
        "prompt_tokens": 40, "completion_tokens": 8192, "total_tokens": 8232
    }
