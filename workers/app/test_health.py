from app.main import health, process_project_message


def test_health_reports_service_status():
    result = health()
    assert result["status"] == "ok"
    assert result["service"] == "nexora-workers"
    assert "queue" in result


def test_project_message_waits_for_real_provider():
    import json

    payload = {
        "id": "test-job",
        "description": "Prepare a short research report.",
        "formats": ["DOCX", "PDF"],
    }
    assert process_project_message(json.dumps(payload)) == (
        "test-job",
        "awaiting_provider",
        "Request validated. AI generation provider is not configured yet.",
    )


def test_configured_provider_does_not_claim_generation_is_ready(monkeypatch):
    import json

    monkeypatch.setenv("AI_PROVIDER", "openai_compatible")
    monkeypatch.setenv("AI_BASE_URL", "https://provider.example/v1")
    monkeypatch.setenv("AI_MODEL", "test-model")
    monkeypatch.setenv("AI_API_KEY", "test-secret")
    payload = {
        "id": "test-job-configured",
        "description": "Prepare a short research report.",
        "formats": ["DOCX"],
    }
    assert process_project_message(json.dumps(payload)) == (
        "test-job-configured",
        "awaiting_pipeline",
        "AI provider is configured. Document generation and artifact delivery are not connected yet.",
    )
