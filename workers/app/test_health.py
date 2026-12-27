from app.main import health

def test_health_reports_service_status():
    assert health() == {"status": "ok", "service": "nexora-workers"}
