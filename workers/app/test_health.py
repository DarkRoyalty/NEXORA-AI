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
