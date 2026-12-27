import asyncio

import pytest

from app.ai_gateway import AISettings, AIGateway, ProviderNotConfigured, provider_status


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
