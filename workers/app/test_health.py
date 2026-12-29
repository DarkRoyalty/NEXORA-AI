import json
import pytest

from fastapi import HTTPException

import app.main as worker_main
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
        "ready_to_generate",
        "Request validated. Starting AI content generation.",
    )



def test_artifact_signing_requires_internal_token(monkeypatch):
    from app.main import SignArtifactRequest, sign_artifact

    monkeypatch.setenv("INTERNAL_API_TOKEN", "test-internal-secret")
    monkeypatch.setattr(worker_main, "verify_artifact_integrity", lambda key, size, digest: None)
    monkeypatch.setattr(worker_main, "create_download_url", lambda key, expires_in=300: "https://files.example/signed")
    request = SignArtifactRequest(
        key="projects/123/report.pdf",
        expected_size_bytes=42,
        expected_sha256="a" * 64,
    )
    result = sign_artifact(request, x_internal_token="test-internal-secret")
    assert result["downloadUrl"] == "https://files.example/signed"

    try:
        sign_artifact(SignArtifactRequest(key="projects/123/report.pdf", expected_size_bytes=42, expected_sha256="a" * 64), x_internal_token="wrong")
        assert False, "invalid internal token must be rejected"
    except HTTPException as error:
        assert error.status_code == 401



def test_artifact_stream_requires_internal_token(monkeypatch):
    from app.main import StreamArtifactRequest, stream_artifact

    monkeypatch.setenv("INTERNAL_API_TOKEN", "stream-secret")
    with pytest.raises(HTTPException) as error:
        stream_artifact(
            StreamArtifactRequest(
                key="projects/job-1/report.pdf",
                expected_size_bytes=4,
                expected_sha256="a" * 64,
            ),
            x_internal_token="wrong",
        )
    assert error.value.status_code == 401


def test_artifact_stream_returns_only_verified_staged_bytes(monkeypatch):
    import asyncio
    from io import BytesIO
    from app.main import StreamArtifactRequest, stream_artifact

    payload = b"safe document bytes"
    staged = BytesIO(payload)
    monkeypatch.setenv("INTERNAL_API_TOKEN", "stream-secret")
    monkeypatch.setattr(
        worker_main,
        "prepare_verified_artifact_download",
        lambda key, size, digest: (staged, "application/pdf"),
    )
    response = stream_artifact(
        StreamArtifactRequest(
            key="projects/job-1/report.pdf",
            expected_size_bytes=len(payload),
            expected_sha256="a" * 64,
        ),
        x_internal_token="stream-secret",
    )

    async def read_body():
        return b"".join([chunk async for chunk in response.body_iterator])

    assert asyncio.run(read_body()) == payload
    assert response.headers["content-length"] == str(len(payload))
    assert response.headers["cache-control"] == "no-store"
    assert "report.pdf" in response.headers["content-disposition"]


def test_artifact_signing_rejects_keys_outside_project_prefix(monkeypatch):
    from app.main import SignArtifactRequest, sign_artifact

    monkeypatch.setenv("INTERNAL_API_TOKEN", "test-internal-secret")
    try:
        sign_artifact(
            SignArtifactRequest(key="private/other-user/report.pdf", expected_size_bytes=42, expected_sha256="a" * 64),
            x_internal_token="test-internal-secret",
        )
        assert False, "invalid artifact key must be rejected"
    except HTTPException as error:
        assert error.status_code == 400



def test_preview_is_bounded_and_contains_document_sections():
    preview = worker_main._build_preview({
        "title": "Project title",
        "summary": "Short summary",
        "sections": [
            {"heading": "Introduction", "body": ["First paragraph", "Second paragraph"]},
        ],
        "slides": [
            {"title": "Overview", "bullets": ["One", "Two"]},
        ],
    })
    assert preview["title"] == "Project title"
    assert preview["sections"][0]["heading"] == "Introduction"
    assert preview["sections"][0]["body"][0] == "First paragraph"
    assert preview["slides"][0]["bullets"] == ["One", "Two"]



def test_newer_completed_version_wins_current_pointer(monkeypatch):
    calls = []

    def fake_eval(script, numkeys, *args):
        calls.append((numkeys, args))
        return 1

    monkeypatch.setattr(worker_main.redis_client, "eval", fake_eval)
    assert worker_main._mark_current_version("root-123", "version-3", 3) is True
    assert calls[0][0] == 1
    assert calls[0][1] == ("nexora:project:root-123", "3", "version-3")



def test_revision_context_prefers_immutable_source_content():
    context = worker_main._build_revision_context('{"title":"Previous"}', '{"title":"Preview"}')
    assert "Existing project version content to revise" in context
    assert '"Previous"' in context


def test_revision_context_falls_back_to_preview():
    context = worker_main._build_revision_context(None, '{"title":"Preview"}')
    assert "Existing project version preview" in context
    assert "Preview" in context



def test_user_edited_content_can_rebuild_without_ai_provider():
    payload = {
        "id": "edited-version",
        "description": "User edited document content",
        "formats": ["DOCX", "PDF"],
        "editedContent": {
            "title": "Updated report",
            "summary": "An edited summary",
            "sections": [{"heading": "Overview", "body": ["Updated paragraph"]}],
            "slides": [],
            "sheets": [],
        },
    }
    job_id, status, message = worker_main.process_project_message(json.dumps(payload))
    assert job_id == "edited-version"
    assert status == "ready_to_generate"
    assert "Edited document content validated" in message


def test_user_edited_content_rejects_invalid_structure():
    payload = {
        "id": "edited-version",
        "description": "User edited document content",
        "formats": ["DOCX"],
        "editedContent": {"title": 123, "summary": "Invalid title"},
    }
    with pytest.raises(ValueError):
        worker_main.process_project_message(json.dumps(payload))



def test_office_editor_accepts_structured_tables_slides_and_workbook_cells():
    payload = {
        "id": "office-structured-edit",
        "description": "Edit all Office content areas",
        "formats": ["DOCX", "PPTX", "XLSX"],
        "editedContent": {
            "title": "Updated Office project",
            "summary": "Updated summary",
            "sections": [{"heading": "Overview", "body": ["Paragraph one", "Paragraph two"]}],
            "slides": [{"title": "Roadmap", "bullets": ["Phase one"], "notes": "Presenter notes stay attached", "design": {"background": "F4F0FF", "titleColor": "4A2870", "textColor": "24202A", "titleSize": 30, "bodySize": 18}}],
            "tables": [{"name": "Targets", "headers": ["Metric", "Value"], "rows": [["Growth", "12%"]]}],
            "sheets": [{"name": "Budget", "rows": [["Item", "Amount"], ["Rent", "1200"], ["Total", "=SUM(B2:B2)"]], "cellStyles": [{"cell": "B2", "bold": True, "fontSize": 14, "numberFormat": "0.00", "fillColor": "FFFFFF", "fontColor": "222222", "dataType": "number", "alignment": "right"}]}],
            "style": {"bold": True, "italic": False, "fontSize": 12},
        },
    }
    job_id, status, message = worker_main.process_project_message(json.dumps(payload))
    assert job_id == "office-structured-edit"
    assert status == "ready_to_generate"
    assert "validated" in message


def test_office_editor_rejects_workbook_rows_outside_supported_grid():
    payload = {
        "id": "office-grid-limit",
        "description": "Reject an oversized workbook row",
        "formats": ["XLSX"],
        "editedContent": {
            "title": "Workbook",
            "summary": "Test",
            "sheets": [{"name": "Data", "rows": [["x"] * 61]}],
        },
    }
    with pytest.raises(ValueError, match="workbook row"):
        worker_main.process_project_message(json.dumps(payload))


def test_office_editor_rejects_malformed_slide_notes_and_cells():
    payload = {
        "id": "office-malformed",
        "description": "Reject malformed content",
        "formats": ["PPTX"],
        "editedContent": {
            "title": "Presentation",
            "summary": "Test",
            "slides": [{"title": "Slide", "bullets": ["Point"], "notes": 123}],
        },
    }
    with pytest.raises(ValueError, match="notes"):
        worker_main.process_project_message(json.dumps(payload))

def test_office_editor_rejects_out_of_bounds_cell_style():
    payload = {
        "id": "office-cell-style-limit",
        "description": "Reject a cell style outside the supported grid",
        "formats": ["XLSX"],
        "editedContent": {
            "title": "Workbook",
            "summary": "Test",
            "sheets": [{"name": "Data", "rows": [["x"]], "cellStyles": [{"cell": "ZZ900", "bold": True}]}],
        },
    }
    with pytest.raises(ValueError, match="outside supported grid"):
        worker_main.process_project_message(json.dumps(payload))


def test_office_editor_rejects_invalid_slide_theme_color():
    payload = {
        "id": "office-slide-theme-invalid",
        "description": "Reject malformed slide color",
        "formats": ["PPTX"],
        "editedContent": {
            "title": "Presentation",
            "summary": "Test",
            "slides": [{"title": "Slide", "bullets": [], "notes": "", "design": {"background": "not-a-color"}}],
        },
    }
    with pytest.raises(ValueError, match="background"):
        worker_main.process_project_message(json.dumps(payload))




def test_office_editor_rejects_invalid_cell_data_type_and_alignment():
    for style, message in (
        ({"cell": "A1", "dataType": "binary"}, "data type"),
        ({"cell": "A1", "alignment": "diagonal"}, "alignment"),
    ):
        payload = {
            "id": "office-cell-style-invalid",
            "description": "Reject unsupported cell settings",
            "formats": ["XLSX"],
            "editedContent": {
                "title": "Workbook",
                "summary": "Test",
                "sheets": [{"name": "Data", "rows": [["x"]], "cellStyles": [style]}],
            },
        }
        with pytest.raises(ValueError, match=message):
            worker_main.process_project_message(json.dumps(payload))



def test_office_editor_accepts_powerpoint_layout_and_chart_data():
    payload = {
        "id": "pptx-chart-edit",
        "description": "Build an editable presentation chart",
        "formats": ["PPTX"],
        "editedContent": {
            "title": "Quarterly results",
            "summary": "Revenue overview",
            "slides": [{
                "title": "Revenue",
                "bullets": [],
                "notes": "Explain the trend",
                "design": {"layout": "title_only"},
                "charts": [{
                    "type": "line",
                    "title": "Revenue trend",
                    "categories": ["Q1", "Q2"],
                    "series": [{"name": "Revenue", "values": [10, 12.5]}],
                }],
            }],
        },
    }
    job_id, status, message = worker_main.process_project_message(json.dumps(payload))
    assert job_id == "pptx-chart-edit"
    assert status == "ready_to_generate"
    assert "validated" in message


def test_office_editor_rejects_invalid_powerpoint_chart_data():
    for chart, message in (
        ({"type": "surface", "categories": ["Q1"], "series": [{"name": "Revenue", "values": [1]}]}, "chart type"),
        ({"type": "bar", "categories": ["Q1", "Q2"], "series": [{"name": "Revenue", "values": [1]}]}, "chart values"),
        ({"type": "pie", "categories": ["Q1"], "series": [{"name": "Revenue", "values": [float("nan")]}]}, "chart values"),
    ):
        payload = {
            "id": "pptx-chart-invalid",
            "description": "Reject malformed chart data",
            "formats": ["PPTX"],
            "editedContent": {
                "title": "Presentation",
                "summary": "Test",
                "slides": [{"title": "Chart", "bullets": [], "charts": [chart]}],
            },
        }
        with pytest.raises(ValueError, match=message):
            worker_main.process_project_message(json.dumps(payload))


def test_office_editor_rejects_invalid_powerpoint_layout():
    payload = {
        "id": "pptx-layout-invalid",
        "description": "Reject unsupported layout",
        "formats": ["PPTX"],
        "editedContent": {
            "title": "Presentation",
            "summary": "Test",
            "slides": [{"title": "Slide", "bullets": [], "design": {"layout": "custom-xml"}}],
        },
    }
    with pytest.raises(ValueError, match="layout"):
        worker_main.process_project_message(json.dumps(payload))


def test_office_editor_accepts_editable_workbook_chart():
    payload = {
        "id": "xlsx-chart-edit",
        "description": "Build an editable workbook chart",
        "formats": ["XLSX"],
        "editedContent": {
            "title": "Sales",
            "summary": "Monthly sales",
            "sheets": [{
                "name": "Sales",
                "rows": [["Month", "Revenue"], ["Jan", "10"], ["Feb", "15"]],
                "charts": [{
                    "type": "bar", "title": "Revenue", "categoryColumn": "A",
                    "valueColumns": ["B"], "headerRow": 1, "firstDataRow": 2, "lastDataRow": 3
                }]
            }]
        },
    }
    job_id, status, message = worker_main.process_project_message(json.dumps(payload))
    assert job_id == "xlsx-chart-edit"
    assert status == "ready_to_generate"
    assert "validated" in message


def test_office_editor_rejects_invalid_workbook_chart():
    invalid_charts = [
        ({"type": "surface", "categoryColumn": "A", "valueColumns": ["B"], "headerRow": 1, "firstDataRow": 2, "lastDataRow": 3}, "chart type"),
        ({"type": "bar", "categoryColumn": "A", "valueColumns": ["B"], "headerRow": 2, "firstDataRow": 2, "lastDataRow": 3}, "row range"),
        ({"type": "line", "categoryColumn": "ZZZ", "valueColumns": ["B"], "headerRow": 1, "firstDataRow": 2, "lastDataRow": 3}, "category column"),
    ]
    for chart, message in invalid_charts:
        payload = {
            "id": "xlsx-chart-invalid",
            "description": "Reject malformed workbook chart",
            "formats": ["XLSX"],
            "editedContent": {
                "title": "Sales",
                "summary": "Test",
                "sheets": [{"name": "Sales", "rows": [["Month", "Revenue"], ["Jan", "10"]], "charts": [chart]}],
            },
        }
        with pytest.raises(ValueError, match=message):
            worker_main.process_project_message(json.dumps(payload))


def test_office_editor_rejects_workbook_charts_without_real_data():
    cases = [
        (
            [["Month", "Revenue"], ["Jan", "10"]],
            {"type": "bar", "categoryColumn": "A", "valueColumns": ["B"], "headerRow": 1, "firstDataRow": 2, "lastDataRow": 3},
            "exceeds available sheet data",
        ),
        (
            [["Month", "Revenue"], ["Jan", "10"], ["Feb", "not-a-number"]],
            {"type": "bar", "categoryColumn": "A", "valueColumns": ["B"], "headerRow": 1, "firstDataRow": 2, "lastDataRow": 3},
            "values must be numeric",
        ),
        (
            [["Month", "Revenue"], ["Jan", "10"], ["", "12"]],
            {"type": "line", "categoryColumn": "A", "valueColumns": ["B"], "headerRow": 1, "firstDataRow": 2, "lastDataRow": 3},
            "category data is missing",
        ),
        (
            [["Month", "Revenue", "Costs"], ["Jan", "10", "4"], ["Feb", "12", "5"]],
            {"type": "pie", "categoryColumn": "A", "valueColumns": ["B", "C"], "headerRow": 1, "firstDataRow": 2, "lastDataRow": 3},
            "pie chart requires exactly one value column",
        ),
        (
            [["Month", "Revenue"], ["Jan", "10"], ["Feb"]],
            {"type": "bar", "categoryColumn": "A", "valueColumns": ["B"], "headerRow": 1, "firstDataRow": 2, "lastDataRow": 3},
            "value data is missing",
        ),
    ]
    for rows, chart, message in cases:
        payload = {
            "id": "xlsx-chart-data-invalid",
            "description": "Reject chart definitions without valid backing data",
            "formats": ["XLSX"],
            "editedContent": {
                "title": "Sales",
                "summary": "Test",
                "sheets": [{"name": "Sales", "rows": rows, "charts": [chart]}],
            },
        }
        with pytest.raises(ValueError, match=message):
            worker_main.process_project_message(json.dumps(payload))


def test_office_editor_rejects_invalid_rich_text_fragments():
    cases = [
        ({"sections": [{"heading": "Body", "body": ["Text"], "bodyRuns": [[{"text": "Bad", "fontSize": 49}]]}]}, "rich text font size"),
        ({"sections": [{"heading": "Body", "body": ["Text"], "bodyRuns": [[{"text": "Bad", "textColor": "GGGGGG"}]]}]}, "rich text color"),
        ({"sections": [{"heading": "Body", "body": ["Text"], "bodyRuns": [[{"text": "Bad", "bold": "yes"}]]}]}, "rich text bold"),
        ({"sections": [{"heading": "Body", "body": ["Text"], "bodyRuns": [[{"text": "x"} for _ in range(51)]]}]}, "rich text fragments"),
    ]
    for changed, message in cases:
        edited_content = {"title": "Formatting", "summary": "Test", "sections": [], "slides": []}
        edited_content.update(changed)
        payload = {
            "id": "rich-text-invalid",
            "description": "Reject invalid rich text",
            "formats": ["DOCX"],
            "editedContent": edited_content,
        }
        with pytest.raises(ValueError, match=message):
            worker_main.process_project_message(json.dumps(payload))


def test_office_editor_rejects_invalid_rich_text_formatting():
    cases = [
        (
            {"sections": [{"heading": "Body", "body": ["Text"], "bodyStyles": [{"textColor": "GGGGGG"}]}]},
            "paragraph text color",
        ),
        (
            {"sections": [{"heading": "Body", "body": ["Text"], "bodyStyles": [{"alignment": "diagonal"}]}]},
            "paragraph alignment",
        ),
        (
            {"sections": [{"heading": "Body", "body": ["Text"], "bodyStyles": [{"underline": "yes"}]}]},
            "underline style",
        ),
        (
            {"slides": [{"title": "Slide", "bullets": [], "design": {"titleAlignment": "justify"}}]},
            "titleAlignment",
        ),
        (
            {"slides": [{"title": "Slide", "bullets": [], "design": {"bodyItalic": "yes"}}]},
            "bodyItalic",
        ),
    ]
    for changed, message in cases:
        edited_content = {"title": "Formatting", "summary": "Test", "sections": [], "slides": []}
        edited_content.update(changed)
        payload = {
            "id": "office-rich-format-invalid",
            "description": "Reject unsupported rich formatting",
            "formats": ["DOCX", "PPTX"],
            "editedContent": edited_content,
        }
        with pytest.raises(ValueError, match=message):
            worker_main.process_project_message(json.dumps(payload))


def test_office_editor_rejects_invalid_page_and_table_layout_options():
    cases = [
        ({"pageLayout": {"size": "A3"}}, "page size"),
        ({"pageLayout": {"orientation": "diagonal"}}, "page orientation"),
        ({"pageLayout": {"margin": "huge"}}, "page margin"),
        ({"pageLayout": {"pageNumbers": "yes"}}, "page numbering"),
        ({"tables": [{"name": "T", "headers": ["A"], "rows": [], "headerFill": "GGGGGG"}]}, "table headerFill"),
        ({"tables": [{"name": "T", "headers": ["A"], "rows": [], "alignment": "diagonal"}]}, "table alignment"),
        ({"tables": [{"name": "T", "headers": ["A"], "rows": [], "bandedRows": "yes"}]}, "banded rows"),
    ]
    for changed, message in cases:
        edited_content = {"title": "Layout", "summary": "Test", "sections": [], "slides": [], "tables": []}
        edited_content.update(changed)
        payload = {
            "id": "office-layout-invalid",
            "description": "Reject invalid document layout options",
            "formats": ["DOCX"],
            "editedContent": edited_content,
        }
        with pytest.raises(ValueError, match=message):
            worker_main.process_project_message(json.dumps(payload))


def test_office_editor_validates_powerpoint_slide_table():
    valid = {
        "id": "pptx-table-valid",
        "description": "Create editable slide table",
        "formats": ["PPTX"],
        "editedContent": {
            "title": "Presentation",
            "summary": "Test",
            "slides": [{
                "title": "Status",
                "bullets": [],
                "table": {
                    "headers": ["Area", "Status"],
                    "rows": [["Mobile", "Ready"]],
                    "headerFill": "4A2870",
                    "headerTextColor": "FFFFFF",
                    "bandFill": "F3EFF8",
                    "borderColor": "D8D0E2",
                    "bandedRows": True,
                },
            }],
        },
    }
    assert worker_main.process_project_message(json.dumps(valid))[1] == "ready_to_generate"

    invalid_cases = [
        ({"headers": [], "rows": [["Mobile"]]}, "rows require headers"),
        ({"headers": ["A"] * 9, "rows": []}, "dimensions"),
        ({"headers": ["A"], "rows": [["x"] * 9]}, "table row"),
        ({"headers": ["A"], "rows": [], "headerFill": "GGGGGG"}, "headerFill"),
        ({"headers": ["A"], "rows": [], "bandedRows": "yes"}, "banded rows"),
    ]
    for table, message in invalid_cases:
        payload = {
            "id": "pptx-table-invalid",
            "description": "Reject invalid PowerPoint table",
            "formats": ["PPTX"],
            "editedContent": {
                "title": "Presentation",
                "summary": "Test",
                "slides": [{"title": "Slide", "bullets": [], "table": table}],
            },
        }
        with pytest.raises(ValueError, match=message):
            worker_main.process_project_message(json.dumps(payload))


def test_office_editor_validates_image_attachments_and_limits():
    image = {
        "data": "data:image/jpeg;base64,AAAA",
        "alt": "Example image",
        "width": 3.5,
        "alignment": "right",
        "crop": False,
    }
    valid = {
        "id": "image-attachment-valid",
        "description": "Attach a picture to an office file",
        "formats": ["DOCX", "PPTX"],
        "editedContent": {
            "title": "Visual report",
            "summary": "Image validation",
            "sections": [{"heading": "Reference", "body": ["Text"], "image": image}],
            "slides": [{"title": "Slide", "bullets": [], "image": image}],
        },
    }
    assert worker_main.process_project_message(json.dumps(valid))[1] == "ready_to_generate"

    invalid_specs = [
        ({"data": "data:image/svg+xml;base64,AAAA", "alt": "SVG", "width": 3.0}, "data is invalid"),
        ({"data": "data:image/jpeg;base64," + ("A" * 520_001), "alt": "Large", "width": 3.0}, "data is invalid"),
        ({"data": "data:image/jpeg;base64,AAAA", "alt": "Wide", "width": 9.0}, "width is invalid"),
        ({"data": "data:image/jpeg;base64,AAAA", "alt": "Bad alignment", "width": 3.0, "alignment": "diagonal"}, "alignment is invalid"),
        ({"data": "data:image/jpeg;base64,AAAA", "alt": "Bad crop", "width": 3.0, "crop": "yes"}, "crop option is invalid"),
    ]
    for spec, message in invalid_specs:
        payload = {
            "id": "image-attachment-invalid",
            "description": "Reject unsafe image attachment metadata",
            "formats": ["DOCX"],
            "editedContent": {
                "title": "Visual report",
                "summary": "Image validation",
                "sections": [{"heading": "Reference", "body": [], "image": spec}],
            },
        }
        with pytest.raises(ValueError, match=message):
            worker_main.process_project_message(json.dumps(payload))

    too_many = {
        "id": "image-attachment-count",
        "description": "Limit image count",
        "formats": ["DOCX"],
        "editedContent": {
            "title": "Visual report",
            "summary": "Image count",
            "sections": [
                {"heading": f"Section {index}", "body": [], "image": image}
                for index in range(7)
            ],
        },
    }
    with pytest.raises(ValueError, match="too many images"):
        worker_main.process_project_message(json.dumps(too_many))



def test_office_editor_validates_freeform_slide_elements():
    base = {
        "title": "Slide layers", "summary": "Editable objects",
        "slides": [{"title": "Canvas", "bullets": [], "elements": [
            {"type": "text", "text": "Callout", "x": 1.0, "y": 1.0, "width": 3.0, "height": 1.0, "fill": "B88CFF", "textColor": "24202A", "fontSize": 24, "bold": True, "alignment": "center"},
            {"type": "rectangle", "x": 5.0, "y": 1.0, "width": 2.0, "height": 1.0},
        ]}],
    }
    assert worker_main._validate_edited_content(base)["title"] == "Slide layers"
    invalid = [
        ({"type": "video"}, "element type"),
        ({"type": "text", "x": -1.0}, "position"),
        ({"type": "rectangle", "width": 0.1}, "dimensions"),
        ({"type": "ellipse", "fill": "GGGGGG"}, "fill"),
        ({"type": "line", "bold": "yes"}, "bold"),
    ]
    for element, message in invalid:
        payload = {"title": "Invalid layer", "summary": "Test", "slides": [{"title": "Canvas", "bullets": [], "elements": [element]}]}
        with pytest.raises(ValueError, match=message):
            worker_main._validate_edited_content(payload)
    too_many = {"title": "Too many layers", "summary": "Test", "slides": [{"title": "Canvas", "bullets": [], "elements": [{"type": "text"}] * 41}]}
    with pytest.raises(ValueError, match="layer limit"):
        worker_main._validate_edited_content(too_many)

def test_internal_research_search_requires_internal_token(monkeypatch):
    import asyncio
    from app.main import ResearchSearchRequest, internal_research_search

    monkeypatch.setenv("INTERNAL_API_TOKEN", "research-internal-secret")
    monkeypatch.setattr(
        worker_main,
        "search_crossref",
        lambda query, limit=8: asyncio.sleep(0, result=[{
            "title": "Verified paper",
            "authors": ["A. Author"],
            "year": "2025",
            "containerTitle": "Journal",
            "publisher": "Publisher",
            "type": "journal-article",
            "doi": "10.1234/example",
            "url": "https://doi.org/10.1234/example",
            "metadataVerified": True,
            "verificationProvider": "Crossref",
        }]),
    )
    result = asyncio.run(internal_research_search(
        ResearchSearchRequest(query="AI in education", limit=3),
        x_internal_token="research-internal-secret",
    ))
    assert result["provider"] == "Crossref"
    assert result["metadataOnly"] is True
    assert result["sources"][0]["doi"] == "10.1234/example"

    with pytest.raises(HTTPException) as error:
        asyncio.run(internal_research_search(
            ResearchSearchRequest(query="AI in education"),
            x_internal_token="wrong-token",
        ))
    assert error.value.status_code == 401


def test_internal_research_search_validates_query_and_limit(monkeypatch):
    import asyncio
    from app.main import ResearchSearchRequest, internal_research_search

    monkeypatch.setenv("INTERNAL_API_TOKEN", "research-internal-secret")
    with pytest.raises(HTTPException) as short_query:
        asyncio.run(internal_research_search(
            ResearchSearchRequest(query="AI"),
            x_internal_token="research-internal-secret",
        ))
    assert short_query.value.status_code == 400

    with pytest.raises(HTTPException) as bad_limit:
        asyncio.run(internal_research_search(
            ResearchSearchRequest(query="AI in education", limit=9),
            x_internal_token="research-internal-secret",
        ))
    assert bad_limit.value.status_code == 400

def test_edited_project_accepts_verified_research_sources():
    from app.main import _validate_edited_content

    source = {
        "title": "Verified paper",
        "authors": ["A. Author"],
        "year": "2025",
        "containerTitle": "Journal",
        "publisher": "Publisher",
        "type": "journal-article",
        "doi": "10.1234/example",
        "url": "https://doi.org/10.1234/example",
        "metadataVerified": True,
        "verificationProvider": "Crossref",
    }
    content = {
        "title": "Research project",
        "summary": "",
        "sections": [{"heading": "Verified references", "body": ["[1] A. Author (2025). Verified paper. Journal. https://doi.org/10.1234/example"]}],
        "slides": [{"title": "References", "bullets": ["[1] Verified paper"]}],
        "sheets": [{"name": "Sources", "rows": [["Title", "DOI"], ["Verified paper", "10.1234/example"]]}],
        "tables": [],
        "sources": [source],
    }
    validated = _validate_edited_content(content)
    assert validated["sources"][0]["doi"] == "10.1234/example"
    assert validated["sources"][0]["url"] == "https://doi.org/10.1234/example"


def test_edited_project_rejects_mismatched_research_source_url():
    from copy import deepcopy
    from app.main import _validate_edited_content

    content = {
        "title": "Research project",
        "summary": "",
        "sections": [],
        "slides": [],
        "sheets": [],
        "tables": [],
        "sources": [{
            "title": "Verified paper",
            "authors": [],
            "doi": "10.1234/example",
            "url": "https://example.com/paper",
        }],
    }
    with pytest.raises(ValueError, match="URL does not match"):
        _validate_edited_content(deepcopy(content))


def test_edited_project_rejects_duplicate_research_dois():
    from app.main import _validate_edited_content

    source = {
        "title": "Verified paper",
        "authors": [],
        "doi": "10.1234/example",
        "url": "https://doi.org/10.1234/example",
    }
    content = {
        "title": "Research project",
        "summary": "",
        "sections": [],
        "slides": [],
        "sheets": [],
        "tables": [],
        "sources": [source, dict(source)],
    }
    with pytest.raises(ValueError, match="duplicate source DOIs"):
        _validate_edited_content(content)

def test_edited_project_rejects_unknown_inline_citation_source():
    from app.main import _validate_edited_content

    content = {
        "title": "Research project",
        "summary": "",
        "sections": [{"heading": "Evidence", "body": ["Claim {{cite:10.1234/unknown}}"]}],
        "slides": [],
        "sheets": [],
        "tables": [],
        "sources": [],
    }
    with pytest.raises(ValueError, match="unknown source DOI"):
        _validate_edited_content(content)


def test_edited_project_rejects_unknown_citation_style():
    from app.main import _validate_edited_content

    content = {
        "title": "Research project",
        "summary": "",
        "sections": [],
        "slides": [],
        "sheets": [],
        "tables": [],
        "citationStyle": "invented",
    }
    with pytest.raises(ValueError, match="citation style is invalid"):
        _validate_edited_content(content)




def test_ai_generated_content_is_validated_before_rendering(monkeypatch):
    import asyncio

    monkeypatch.setenv("AI_PROVIDER", "openai_compatible")
    monkeypatch.setenv("AI_BASE_URL", "https://provider.example/v1")
    monkeypatch.setenv("AI_MODEL", "test-model")
    monkeypatch.setenv("AI_API_KEY", "test-secret")

    class InvalidGateway:
        async def generate_json(self, *, system: str, prompt: str) -> dict:
            return {"title": 123, "summary": "Malformed provider output"}

    states = []
    monkeypatch.setattr(worker_main, "AIGateway", InvalidGateway)
    monkeypatch.setattr(worker_main, "_set_job_state", lambda job_id, status, message: states.append(status))

    payload = {
        "id": "invalid-ai-output",
        "name": "Validation test",
        "description": "Create a short report.",
        "formats": ["DOCX"],
    }

    with pytest.raises(ValueError, match="Edited document content is invalid"):
        asyncio.run(worker_main.process_and_generate(json.dumps(payload)))

    assert "generating_content" in states
    assert "creating_files" not in states


def test_artifact_signing_rejects_traversal_and_nested_keys(monkeypatch):
    from app.main import SignArtifactRequest, sign_artifact

    monkeypatch.setenv("INTERNAL_API_TOKEN", "test-internal-secret")
    invalid_keys = [
        "projects/../report.pdf",
        "projects/job/subdir/report.pdf",
        "projects/job\\\\report.pdf",
        "projects//report.pdf",
    ]
    for key in invalid_keys:
        try:
            sign_artifact(
                SignArtifactRequest(key=key, expected_size_bytes=1, expected_sha256="a" * 64),
                x_internal_token="test-internal-secret",
            )
            assert False, f"invalid artifact key must be rejected: {key}"
        except HTTPException as error:
            assert error.status_code == 400


def test_generation_persists_artifacts_and_marks_project_version(monkeypatch, tmp_path):
    import asyncio
    from app.main import process_and_generate

    class FakeRedis:
        def __init__(self):
            self.hashes = {}

        def hset(self, key, mapping):
            self.hashes.setdefault(key, {}).update(mapping)

    fake_redis = FakeRedis()
    states = []
    version_updates = []
    events = []
    generated_file = tmp_path / "report.docx"
    generated_file.write_bytes(b"test-docx")

    monkeypatch.setattr(worker_main, "redis_client", fake_redis)
    monkeypatch.setattr(
        worker_main,
        "_set_job_state",
        lambda job_id, status, message: (states.append((status, message)), events.append(("state", status))),
    )
    monkeypatch.setattr(
        worker_main,
        "generate_artifacts",
        lambda **kwargs: [generated_file],
    )
    monkeypatch.setattr(
        worker_main,
        "upload_artifacts",
        lambda job_id, paths: [
            {"name": paths[0].name, "key": f"projects/{job_id}/{paths[0].name}"}
        ],
    )
    monkeypatch.setattr(
        worker_main,
        "_mark_current_version",
        lambda root_id, version_id, number: (version_updates.append((root_id, version_id, number)), events.append(("version", version_id))) or True,
    )

    payload = {
        "id": "version-job-2",
        "rootProjectId": "project-root-1",
        "versionNumber": 2,
        "name": "Quarterly report",
        "description": "Rebuild from edited content.",
        "formats": ["DOCX"],
        "editedContent": {
            "title": "Quarterly report",
            "summary": "Validated content",
            "sections": [{"heading": "Results", "body": ["Verified paragraph."]}],
            "slides": [],
            "sheets": [],
            "tables": [],
        },
    }

    asyncio.run(process_and_generate(json.dumps(payload)))

    stored = fake_redis.hashes["nexora:job:version-job-2"]
    assert json.loads(stored["sourceContent"])["title"] == "Quarterly report"
    assert json.loads(stored["preview"])["title"] == "Quarterly report"
    assert json.loads(stored["artifacts"]) == [{
        "name": "report.docx",
        "key": "projects/version-job-2/report.docx",
    }]
    manifest = json.loads(stored["artifactManifest"])
    assert manifest["schemaVersion"] == 1
    assert manifest["jobId"] == "version-job-2"
    assert manifest["algorithm"] == "sha256"
    assert manifest["artifacts"] == [{
        "name": "report.docx",
        "key": "projects/version-job-2/report.docx",
        "sizeBytes": len(b"test-docx"),
        "sha256": __import__("hashlib").sha256(b"test-docx").hexdigest(),
        "contentType": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    }]
    assert states[-1][0] == "completed"
    assert version_updates == [("project-root-1", "version-job-2", 2)]
    assert events.index(("version", "version-job-2")) < events.index(("state", "completed"))


def test_generation_rolls_back_uploaded_files_when_version_commit_fails(monkeypatch, tmp_path):
    import asyncio
    from app.main import process_and_generate

    class FakeRedis:
        def __init__(self):
            self.hashes = {}

        def hset(self, key, mapping):
            self.hashes.setdefault(key, {}).update(mapping)

        def hdel(self, key, *fields):
            for field in fields:
                self.hashes.setdefault(key, {}).pop(field, None)

    fake_redis = FakeRedis()
    generated_file = tmp_path / "report.docx"
    generated_file.write_bytes(b"test-docx")
    cleanup_calls = []
    monkeypatch.setattr(worker_main, "redis_client", fake_redis)
    monkeypatch.setattr(worker_main, "_set_job_state", lambda *args: None)
    monkeypatch.setattr(worker_main, "generate_artifacts", lambda **kwargs: [generated_file])
    monkeypatch.setattr(worker_main, "upload_artifacts", lambda job_id, paths: [
        {"name": paths[0].name, "key": f"projects/{job_id}/{paths[0].name}"}
    ])
    monkeypatch.setattr(worker_main, "delete_artifacts", lambda artifacts: cleanup_calls.extend(artifacts))
    monkeypatch.setattr(
        worker_main,
        "_mark_current_version",
        lambda *args: (_ for _ in ()).throw(RuntimeError("Redis version commit failed")),
    )

    payload = {
        "id": "version-rollback-1",
        "rootProjectId": "project-root-1",
        "versionNumber": 2,
        "name": "Quarterly report",
        "description": "Rebuild from edited content.",
        "formats": ["DOCX"],
        "editedContent": {
            "title": "Quarterly report",
            "summary": "Validated content",
            "sections": [{"heading": "Results", "body": ["Verified paragraph."]}],
            "slides": [],
            "sheets": [],
            "tables": [],
        },
    }

    with pytest.raises(RuntimeError, match="Redis version commit failed"):
        asyncio.run(process_and_generate(json.dumps(payload)))

    assert cleanup_calls == [{
        "name": "report.docx",
        "key": "projects/version-rollback-1/report.docx",
    }]
    assert "artifacts" not in fake_redis.hashes["nexora:job:version-rollback-1"]
    assert "artifactManifest" not in fake_redis.hashes["nexora:job:version-rollback-1"]


def test_recover_processing_jobs_requeues_interrupted_work(monkeypatch):
    from app.main import recover_processing_jobs, PROCESSING_QUEUE_KEY, QUEUE_KEY

    class FakeRedis:
        def __init__(self):
            self.processing = ["job-oldest", "job-newest"]
            self.pending = []

        def rpoplpush(self, source, destination):
            assert source == PROCESSING_QUEUE_KEY
            assert destination == QUEUE_KEY
            if not self.processing:
                return None
            value = self.processing.pop()
            self.pending.insert(0, value)
            return value

    fake = FakeRedis()
    monkeypatch.setattr(worker_main, "redis_client", fake)

    assert recover_processing_jobs() == 2
    assert fake.processing == []
    assert fake.pending == ["job-oldest", "job-newest"]


def test_recover_processing_jobs_is_idempotent_when_processing_list_is_empty(monkeypatch):
    from app.main import recover_processing_jobs

    class FakeRedis:
        def rpoplpush(self, source, destination):
            return None

    monkeypatch.setattr(worker_main, "redis_client", FakeRedis())
    assert recover_processing_jobs() == 0



def test_queue_worker_skips_completed_duplicate_and_acknowledges(monkeypatch):
    import asyncio

    raw = json.dumps({"id": "already-completed"})
    calls = []

    class FakeRedis:
        def __init__(self):
            self.delivered = False

        def brpoplpush(self, source, destination, timeout):
            if not self.delivered:
                self.delivered = True
                return raw
            raise asyncio.CancelledError()

        def hget(self, key, field):
            assert key == "nexora:job:already-completed"
            assert field == "status"
            return "completed"

        def lrem(self, key, count, value):
            calls.append((key, count, value))

    async def unexpected_generation(_):
        raise AssertionError("completed duplicate must not be generated again")

    monkeypatch.setattr(worker_main, "redis_client", FakeRedis())
    monkeypatch.setattr(worker_main, "process_and_generate", unexpected_generation)

    with pytest.raises(asyncio.CancelledError):
        asyncio.run(worker_main.queue_worker())

    assert calls == [(worker_main.PROCESSING_QUEUE_KEY, 1, raw)]


def test_queue_worker_keeps_job_when_failure_state_cannot_be_persisted(monkeypatch):
    import asyncio

    raw = json.dumps({"id": "state-write-failed"})
    removals = []

    class FakeRedis:
        def __init__(self):
            self.delivered = False

        def brpoplpush(self, source, destination, timeout):
            if not self.delivered:
                self.delivered = True
                return raw
            raise asyncio.CancelledError()

        def lrem(self, key, count, value):
            removals.append((key, count, value))

    async def failed_generation(_):
        raise RuntimeError("generation interrupted")

    def failed_state_write(*_args):
        raise RuntimeError("Redis state unavailable")

    monkeypatch.setattr(worker_main, "redis_client", FakeRedis())
    monkeypatch.setattr(worker_main, "process_and_generate", failed_generation)
    monkeypatch.setattr(worker_main, "_set_job_state", failed_state_write)

    with pytest.raises(asyncio.CancelledError):
        asyncio.run(worker_main.queue_worker())

    assert removals == []


def test_artifact_signing_refuses_to_sign_manifest_mismatch(monkeypatch):
    from app.main import SignArtifactRequest, sign_artifact

    monkeypatch.setenv("INTERNAL_API_TOKEN", "test-internal-secret")

    def reject_integrity(key, size, digest):
        raise RuntimeError("object does not match manifest")

    monkeypatch.setattr(worker_main, "verify_artifact_integrity", reject_integrity)
    with pytest.raises(HTTPException) as error:
        sign_artifact(
            SignArtifactRequest(
                key="projects/123/report.pdf",
                expected_size_bytes=42,
                expected_sha256="a" * 64,
            ),
            x_internal_token="test-internal-secret",
        )
    assert error.value.status_code == 409
    assert error.value.detail == "artifact_integrity_check_failed"



def test_generation_error_classifier_retries_provider_timeouts_and_rate_limits():
    import httpx

    retryable, code, _ = worker_main._classify_generation_error(httpx.TimeoutException("timeout"))
    assert retryable is True
    assert code == "provider_or_network_unavailable"

    request = httpx.Request("POST", "https://provider.example/v1/chat/completions")
    response = httpx.Response(429, request=request)
    retryable, code, _ = worker_main._classify_generation_error(httpx.HTTPStatusError("rate limited", request=request, response=response))
    assert retryable is True
    assert code == "provider_temporarily_unavailable"


def test_generation_error_classifier_does_not_retry_permanent_provider_rejection():
    import httpx

    request = httpx.Request("POST", "https://provider.example/v1/chat/completions")
    response = httpx.Response(400, request=request)
    retryable, code, _ = worker_main._classify_generation_error(httpx.HTTPStatusError("bad request", request=request, response=response))
    assert retryable is False
    assert code == "provider_request_rejected"


def test_generation_error_classifier_does_not_retry_permanent_s3_client_error():
    from botocore.exceptions import ClientError

    error = ClientError(
        {"Error": {"Code": "AccessDenied", "Message": "denied"}, "ResponseMetadata": {"HTTPStatusCode": 403}},
        "PutObject",
    )
    retryable, code, _ = worker_main._classify_generation_error(error)
    assert retryable is False
    assert code == "storage_request_rejected"


def test_queue_worker_atomically_requeues_transient_failure(monkeypatch):
    import asyncio

    raw = json.dumps({"id": "retry-job", "attempt": 0})
    eval_calls = []
    removals = []

    class FakeRedis:
        def __init__(self):
            self.delivered = False

        def brpoplpush(self, source, destination, timeout):
            if not self.delivered:
                self.delivered = True
                return raw
            raise asyncio.CancelledError()

        def hget(self, key, field):
            return "generating"

        def eval(self, script, numkeys, *args):
            eval_calls.append((script, numkeys, args))
            return 1

        def lrem(self, key, count, value):
            removals.append((key, count, value))

    async def transient_failure(_):
        import httpx
        raise httpx.TimeoutException("temporary provider timeout")

    async def no_wait(_):
        return None

    monkeypatch.setattr(worker_main, "redis_client", FakeRedis())
    monkeypatch.setattr(worker_main, "process_and_generate", transient_failure)
    monkeypatch.setattr(worker_main.asyncio, "sleep", no_wait)

    with pytest.raises(asyncio.CancelledError):
        asyncio.run(worker_main.queue_worker())

    assert len(eval_calls) == 1
    _, numkeys, args = eval_calls[0]
    assert numkeys == 5
    assert args[0] == worker_main.PROCESSING_QUEUE_KEY
    assert args[1] == worker_main.QUEUE_KEY
    assert args[4] == worker_main.METRICS_KEY
    assert json.loads(args[6]) == {"id": "retry-job", "attempt": 1}
    assert args[9] == "provider_or_network_unavailable"
    assert removals == []


def test_queue_worker_marks_permanent_failure_with_safe_error_code(monkeypatch):
    import asyncio

    raw = json.dumps({"id": "invalid-job", "attempt": 0})
    state_updates = []
    removals = []

    class FakeRedis:
        def __init__(self):
            self.delivered = False

        def brpoplpush(self, source, destination, timeout):
            if not self.delivered:
                self.delivered = True
                return raw
            raise asyncio.CancelledError()

        def hget(self, key, field):
            return None

        def hdel(self, key, *fields):
            return 0

        def lrem(self, key, count, value):
            removals.append((key, count, value))

    async def permanent_failure(_):
        raise ValueError("private internal details must not leak")

    def record_state(*args, **kwargs):
        state_updates.append((args, kwargs))

    monkeypatch.setattr(worker_main, "redis_client", FakeRedis())
    monkeypatch.setattr(worker_main, "process_and_generate", permanent_failure)
    monkeypatch.setattr(worker_main, "_set_job_state", record_state)
    monkeypatch.setattr(worker_main, "_cleanup_failed_job_artifacts", lambda job_id: None)

    with pytest.raises(asyncio.CancelledError):
        asyncio.run(worker_main.queue_worker())

    assert state_updates[0][0][1] == "failed"
    assert state_updates[0][1]["error_code"] == "generation_failed"
    assert state_updates[0][1]["attempt"] == 1
    assert "private internal details" not in state_updates[0][0][2]
    assert removals == [(worker_main.PROCESSING_QUEUE_KEY, 1, raw)]



def test_queue_worker_stops_retrying_after_maximum_attempts(monkeypatch):
    import asyncio
    import httpx

    raw = json.dumps({"id": "retry-exhausted", "attempt": worker_main.MAX_JOB_ATTEMPTS - 1})
    updates = []
    removals = []

    class FakeRedis:
        def __init__(self):
            self.delivered = False

        def brpoplpush(self, source, destination, timeout):
            if not self.delivered:
                self.delivered = True
                return raw
            raise asyncio.CancelledError()

        def hget(self, key, field):
            return "generating"

        def lrem(self, key, count, value):
            removals.append((key, count, value))

    async def transient_failure(_):
        raise httpx.TimeoutException("provider timeout")

    def record_state(*args, **kwargs):
        updates.append((args, kwargs))

    monkeypatch.setattr(worker_main, "redis_client", FakeRedis())
    monkeypatch.setattr(worker_main, "process_and_generate", transient_failure)
    monkeypatch.setattr(worker_main, "_set_job_state", record_state)
    monkeypatch.setattr(worker_main, "_cleanup_failed_job_artifacts", lambda job_id: None)

    with pytest.raises(asyncio.CancelledError):
        asyncio.run(worker_main.queue_worker())

    assert updates[0][0][1] == "failed"
    assert updates[0][1]["attempt"] == worker_main.MAX_JOB_ATTEMPTS
    assert updates[0][1]["error_code"] == "provider_or_network_unavailable"
    assert removals == [(worker_main.PROCESSING_QUEUE_KEY, 1, raw)]



def test_internal_metrics_requires_internal_token(monkeypatch):
    from app.main import internal_metrics

    monkeypatch.setenv("INTERNAL_API_TOKEN", "metrics-secret")
    with pytest.raises(HTTPException) as error:
        internal_metrics(x_internal_token="wrong")
    assert error.value.status_code == 401


def test_internal_metrics_reports_queue_depth_and_generation_counters(monkeypatch):
    from app.main import internal_metrics

    monkeypatch.setenv("INTERNAL_API_TOKEN", "metrics-secret")

    class FakeRedis:
        def hgetall(self, key):
            assert key == worker_main.METRICS_KEY
            return {"jobs_completed": "12", "jobs_retried": "3", "retry:provider_temporarily_unavailable": "3"}

        def llen(self, key):
            return {
                worker_main.QUEUE_KEY: 4,
                worker_main.PROCESSING_QUEUE_KEY: 1,
            }[key]

    monkeypatch.setattr(worker_main, "redis_client", FakeRedis())
    result = internal_metrics(x_internal_token="metrics-secret")
    assert result["queue"] == {"pending": 4, "processing": 1}
    assert result["generation"]["jobs_completed"] == 12
    assert result["generation"]["jobs_retried"] == 3
    assert result["generation"]["retry:provider_temporarily_unavailable"] == 3
    assert result["maxAttempts"] == worker_main.MAX_JOB_ATTEMPTS



def test_ai_gateway_extracts_provider_token_usage():
    import asyncio
    import httpx
    from app.ai_gateway import AIGateway, AISettings

    def handler(request):
        return httpx.Response(200, json={
            "choices": [{"message": {"content": '{"title":"T","summary":"S"}'}}],
            "usage": {"prompt_tokens": 123, "completion_tokens": 45, "total_tokens": 168},
        })

    settings = AISettings("openai_compatible", "https://provider.example/v1", "test-model", "secret")
    gateway = AIGateway(settings=settings, transport=httpx.MockTransport(handler))
    result = asyncio.run(gateway.generate_json(system="system", prompt="brief"))
    assert result["title"] == "T"
    assert gateway.last_usage == {"prompt_tokens": 123, "completion_tokens": 45, "total_tokens": 168}


def test_ai_gateway_marks_usage_unavailable_when_provider_omits_it():
    import asyncio
    import httpx
    from app.ai_gateway import AIGateway, AISettings

    def handler(request):
        return httpx.Response(200, json={
            "choices": [{"message": {"content": '{"title":"T","summary":"S"}'}}]
        })

    settings = AISettings("openai_compatible", "https://provider.example/v1", "test-model", "secret")
    gateway = AIGateway(settings=settings, transport=httpx.MockTransport(handler))
    asyncio.run(gateway.generate_json(system="system", prompt="brief"))
    assert gateway.last_usage is None


def test_ai_gateway_normalizes_compatible_input_output_usage():
    from app.ai_gateway import AIGateway

    assert AIGateway._normalize_usage({"input_tokens": 20, "output_tokens": 10}) == {
        "prompt_tokens": 20, "completion_tokens": 10, "total_tokens": 30
    }
    assert AIGateway._normalize_usage({"prompt_tokens": -1, "completion_tokens": True}) is None


def test_prompt_limit_configuration_is_bounded(monkeypatch):
    from app.main import _max_prompt_chars, DEFAULT_MAX_PROMPT_CHARS

    monkeypatch.delenv("AI_MAX_PROMPT_CHARS", raising=False)
    assert _max_prompt_chars() == DEFAULT_MAX_PROMPT_CHARS
    monkeypatch.setenv("AI_MAX_PROMPT_CHARS", "999999")
    with pytest.raises(ValueError, match="between 10000 and 500000"):
        _max_prompt_chars()


def test_project_message_rejects_oversized_description():
    import json

    payload = {"id": "too-large-description", "description": "x" * 12_001, "formats": ["DOCX"]}
    with pytest.raises(ValueError, match="12000-character limit"):
        process_project_message(json.dumps(payload))



def test_provider_usage_is_accumulated_across_attempts(monkeypatch):
    from app.main import _persist_provider_usage, METRICS_KEY

    class FakeRedis:
        def __init__(self):
            self.hashes = {}

        def eval(self, script, numkeys, job_key, metrics_key, *args):
            assert numkeys == 2
            assert metrics_key == METRICS_KEY
            job = self.hashes.setdefault(job_key, {})
            metrics = self.hashes.setdefault(metrics_key, {})
            fields = ("prompt_tokens", "completion_tokens", "total_tokens")
            changed = False
            for index, field in enumerate(fields):
                present, raw = args[index * 2:index * 2 + 2]
                if present == "1":
                    job[field] = str(int(job.get(field, "0")) + int(raw))
                    metrics["provider_" + field] = str(int(metrics.get("provider_" + field, "0")) + int(raw))
                    changed = True
            if changed:
                job["usageAvailable"] = "true"
                job["providerUsage"] = json.dumps({field: int(job[field]) for field in fields if field in job})
                metrics["provider_usage_reports"] = str(int(metrics.get("provider_usage_reports", "0")) + 1)
            elif "usageAvailable" not in job:
                job["usageAvailable"] = "false"
                job["providerUsage"] = ""
            return int(changed)

    fake = FakeRedis()
    monkeypatch.setattr(worker_main, "redis_client", fake)
    _persist_provider_usage("usage-job", {"prompt_tokens": 100, "completion_tokens": 20, "total_tokens": 120})
    _persist_provider_usage("usage-job", {"prompt_tokens": 50, "completion_tokens": 10, "total_tokens": 60})
    job = fake.hashes["nexora:job:usage-job"]
    assert job["usageAvailable"] == "true"
    assert json.loads(job["providerUsage"]) == {
        "prompt_tokens": 150, "completion_tokens": 30, "total_tokens": 180
    }
    assert fake.hashes[METRICS_KEY]["provider_total_tokens"] == "180"


def test_missing_usage_does_not_erase_usage_from_prior_attempt(monkeypatch):
    from app.main import _persist_provider_usage

    class FakeRedis:
        def __init__(self):
            self.job = {"usageAvailable": "true", "providerUsage": '{"total_tokens":7}', "total_tokens": "7"}

        def eval(self, script, numkeys, job_key, metrics_key, *args):
            assert all(args[index] == "0" for index in (0, 2, 4))
            assert self.job["usageAvailable"] == "true"
            return 0

    fake = FakeRedis()
    monkeypatch.setattr(worker_main, "redis_client", fake)
    _persist_provider_usage("usage-job", None)
    assert fake.job["providerUsage"] == '{"total_tokens":7}'

def test_ai_provider_generation_pipeline_persists_usage_and_version_artifact_manifest(monkeypatch, tmp_path):
    import asyncio
    import hashlib

    class FakeRedis:
        def __init__(self):
            self.hashes = {}

        def hset(self, key, mapping):
            self.hashes.setdefault(key, {}).update(mapping)

        def eval(self, script, numkeys, job_key, metrics_key, *values):
            assert numkeys == 2
            job = self.hashes.setdefault(job_key, {})
            metrics = self.hashes.setdefault(metrics_key, {})
            names = ("prompt_tokens", "completion_tokens", "total_tokens")
            for index, name in enumerate(names):
                if values[index * 2] == "1":
                    amount = int(values[index * 2 + 1])
                    job[name] = str(int(job.get(name, "0")) + amount)
                    metric_name = "provider_" + name
                    metrics[metric_name] = str(int(metrics.get(metric_name, "0")) + amount)
            job["usageAvailable"] = "true"
            job["providerUsage"] = json.dumps({name: int(job[name]) for name in names if name in job})
            return 1

    class FakeGateway:
        available = True

        def __init__(self):
            self.last_usage = None

        async def generate_json(self, *, system, prompt):
            assert "Project name: Provider pipeline test" in prompt
            self.last_usage = {
                "prompt_tokens": 321,
                "completion_tokens": 87,
                "total_tokens": 408,
            }
            return {
                "title": "Provider pipeline test",
                "summary": "Generated by the mocked provider.",
                "sections": [{"heading": "Verified output", "body": ["Provider response reached the document pipeline."]}],
                "slides": [],
                "sheets": [],
                "tables": [],
            }

    fake_redis = FakeRedis()
    generated_file = tmp_path / "provider-report.docx"
    generated_file.write_bytes(b"provider-generated-docx")
    version_updates = []

    monkeypatch.setattr(worker_main, "redis_client", fake_redis)
    monkeypatch.setattr(
        worker_main.AISettings,
        "from_env",
        classmethod(lambda cls: worker_main.AISettings("openai_compatible", "https://provider.test/v1", "test-model", "test-key")),
    )
    monkeypatch.setattr(worker_main, "AIGateway", FakeGateway)
    monkeypatch.setattr(worker_main, "_set_job_state", lambda job_id, status, message, **kwargs: fake_redis.hset(f"nexora:job:{job_id}", {"status": status, "message": message}))
    monkeypatch.setattr(worker_main, "generate_artifacts", lambda **kwargs: [generated_file])
    monkeypatch.setattr(
        worker_main,
        "upload_artifacts",
        lambda job_id, paths: [{"name": paths[0].name, "key": f"projects/{job_id}/{paths[0].name}"}],
    )
    monkeypatch.setattr(
        worker_main,
        "_mark_current_version",
        lambda root_id, version_id, number: version_updates.append((root_id, version_id, number)) or True,
    )

    payload = {
        "id": "provider-pipeline-job",
        "rootProjectId": "provider-pipeline-root",
        "versionNumber": 3,
        "name": "Provider pipeline test",
        "description": "Create a concise project report.",
        "formats": ["DOCX"],
    }
    asyncio.run(worker_main.process_and_generate(json.dumps(payload)))

    stored = fake_redis.hashes["nexora:job:provider-pipeline-job"]
    assert stored["status"] == "completed"
    assert stored["usageAvailable"] == "true"
    assert json.loads(stored["providerUsage"]) == {
        "prompt_tokens": 321,
        "completion_tokens": 87,
        "total_tokens": 408,
    }
    assert json.loads(stored["sourceContent"])["title"] == "Provider pipeline test"
    manifest = json.loads(stored["artifactManifest"])
    assert manifest["jobId"] == "provider-pipeline-job"
    assert manifest["artifacts"][0]["sha256"] == hashlib.sha256(b"provider-generated-docx").hexdigest()
    assert manifest["artifacts"][0]["sizeBytes"] == len(b"provider-generated-docx")
    assert version_updates == [("provider-pipeline-root", "provider-pipeline-job", 3)]
    assert fake_redis.hashes[worker_main.METRICS_KEY]["provider_total_tokens"] == "408"



def test_mock_provider_to_real_office_artifact_pipeline(monkeypatch):
    """Exercise provider HTTP parsing, schema validation, rendering and manifest commit."""
    import asyncio
    import hashlib
    import io
    import httpx
    from docx import Document
    from app.ai_gateway import AIGateway, AISettings

    provider_content = {
        "title": "End-to-end provider report",
        "summary": "Generated through the configured provider adapter.",
        "sections": [{
            "heading": "Verified pipeline",
            "body": ["This paragraph was returned by the mock HTTP provider and rendered into DOCX."],
        }],
        "slides": [],
        "sheets": [],
        "tables": [],
    }
    request_log = []
    def provider_handler(request):
        request_log.append(request)
        body = json.loads(request.content)
        assert body["model"] == "nexora-ci-model"
        assert body["max_tokens"] == 4096
        assert body["response_format"] == {"type": "json_object"}
        return httpx.Response(200, json={
            "choices": [{
                "finish_reason": "stop",
                "message": {"content": json.dumps(provider_content)},
            }],
            "usage": {"prompt_tokens": 123, "completion_tokens": 77, "total_tokens": 200},
        })

    settings = AISettings(
        provider="openai_compatible",
        base_url="https://provider.test/v1",
        model="nexora-ci-model",
        api_key="ci-provider-secret",
        max_output_tokens=4096,
        output_token_parameter="max_tokens",
        timeout_seconds=45,
    )
    gateway = AIGateway(settings, transport=httpx.MockTransport(provider_handler))

    class FakeRedis:
        def __init__(self):
            self.hashes = {}

        def hset(self, key, mapping):
            self.hashes.setdefault(key, {}).update(mapping)

        def eval(self, script, numkeys, job_key, metrics_key, *values):
            assert numkeys == 2
            job = self.hashes.setdefault(job_key, {})
            metrics = self.hashes.setdefault(metrics_key, {})
            names = ("prompt_tokens", "completion_tokens", "total_tokens")
            for index, name in enumerate(names):
                if values[index * 2] == "1":
                    amount = int(values[index * 2 + 1])
                    job[name] = str(int(job.get(name, "0")) + amount)
                    metric_name = "provider_" + name
                    metrics[metric_name] = str(int(metrics.get(metric_name, "0")) + amount)
            job["usageAvailable"] = "true"
            job["providerUsage"] = json.dumps({name: int(job[name]) for name in names if name in job})
            return 1

    fake_redis = FakeRedis()
    uploaded_objects = {}
    version_updates = []

    monkeypatch.setattr(worker_main, "redis_client", fake_redis)
    monkeypatch.setattr(
        worker_main.AISettings,
        "from_env",
        classmethod(lambda cls: settings),
    )
    monkeypatch.setattr(worker_main, "AIGateway", lambda: gateway)

    def set_state(job_id, status, message, **kwargs):
        fake_redis.hset(f"nexora:job:{job_id}", {"status": status, "message": message})

    def upload(job_id, paths):
        result = []
        for path in paths:
            key = f"projects/{job_id}/{path.name}"
            uploaded_objects[key] = path.read_bytes()
            result.append({"name": path.name, "key": key})
        return result

    monkeypatch.setattr(worker_main, "_set_job_state", set_state)
    monkeypatch.setattr(worker_main, "upload_artifacts", upload)
    monkeypatch.setattr(
        worker_main,
        "_mark_current_version",
        lambda root_id, version_id, number: version_updates.append((root_id, version_id, number)) or True,
    )

    payload = {
        "id": "provider-real-artifact-e2e",
        "rootProjectId": "provider-real-artifact-project",
        "versionNumber": 1,
        "name": "End-to-end provider report",
        "description": "Create a concise report with one verified section.",
        "formats": ["DOCX"],
    }
    asyncio.run(worker_main.process_and_generate(json.dumps(payload)))

    stored = fake_redis.hashes["nexora:job:provider-real-artifact-e2e"]
    assert stored["status"] == "completed"
    assert len(request_log) == 1
    assert request_log[0].headers["authorization"] == "Bearer ci-provider-secret"
    assert stored["usageAvailable"] == "true"
    assert json.loads(stored["providerUsage"]) == {
        "prompt_tokens": 123,
        "completion_tokens": 77,
        "total_tokens": 200,
    }
    assert json.loads(stored["sourceContent"])["title"] == provider_content["title"]
    artifacts = json.loads(stored["artifacts"])
    manifest = json.loads(stored["artifactManifest"])
    assert len(artifacts) == 1
    artifact_key = artifacts[0]["key"]
    artifact_bytes = uploaded_objects[artifact_key]
    assert artifact_bytes.startswith(b"PK")
    document = Document(io.BytesIO(artifact_bytes))
    assert document.paragraphs[0].text == provider_content["title"]
    assert any(
        "This paragraph was returned by the mock HTTP provider" in paragraph.text
        for paragraph in document.paragraphs
    )
    entry = manifest["artifacts"][0]
    assert entry["key"] == artifact_key
    assert entry["sizeBytes"] == len(artifact_bytes)
    assert entry["sha256"] == hashlib.sha256(artifact_bytes).hexdigest()
    assert entry["contentType"] == "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    assert version_updates == [("provider-real-artifact-project", "provider-real-artifact-e2e", 1)]
