from pathlib import Path

from docx import Document
from openpyxl import load_workbook
from pptx import Presentation

from app.generation_pipeline import generate_artifacts


def test_generates_editable_office_files(tmp_path: Path):
    content = {
        "title": "Quarterly plan",
        "summary": "A concise plan for the next quarter.",
        "sections": [{"heading": "Goals", "body": ["Improve onboarding.", "Measure retention."]}],
        "slides": [{"title": "Priority", "bullets": ["Onboarding", "Retention"], "notes": "Speaker note"}],
        "sheets": [{"name": "Metrics", "rows": [["Metric", "Target"], ["Activation", "80%"]]}],
    }
    paths = generate_artifacts(
        content=content,
        formats=["DOCX", "PPTX", "XLSX", "PDF", "ZIP"],
        project_name="Quarterly plan",
        output_dir=tmp_path,
    )
    assert {path.suffix for path in paths} == {".docx", ".pptx", ".xlsx", ".pdf", ".zip"}
    doc = Document(tmp_path / "Quarterly-plan.docx")
    assert doc.paragraphs[0].text == "Quarterly plan"
    deck = Presentation(tmp_path / "Quarterly-plan.pptx")
    assert len(deck.slides) == 2
    workbook = load_workbook(tmp_path / "Quarterly-plan.xlsx")
    assert workbook["Metrics"]["A2"].value == "Activation"
    assert (tmp_path / "Quarterly-plan.pdf").stat().st_size > 500
    assert (tmp_path / "Quarterly-plan-bundle.zip").stat().st_size > 100



def test_rebuilds_artifacts_from_user_edited_content(tmp_path: Path):
    edited_content = {
        "title": "Revised project title",
        "summary": "Updated by the user in the NEXORA editor.",
        "sections": [{"heading": "Content", "body": ["First edited paragraph.", "Second edited paragraph."]}],
        "slides": [{"title": "Preserved slide", "bullets": ["Existing bullet"]}],
        "sheets": [{"name": "Preserved", "rows": [["Field", "Value"], ["Status", "Kept"], ["Total", "=SUM(B2:B2)"]]}],
        "tables": [{"name": "Summary table", "headers": ["Metric", "Value"], "rows": [["Completion", "100%"]]}],
        "style": {"bold": True, "italic": True, "fontSize": 12},
    }
    paths = generate_artifacts(
        content=edited_content,
        formats=["DOCX", "PPTX", "XLSX", "PDF"],
        project_name="Edited project",
        output_dir=tmp_path,
    )
    assert len(paths) == 3
    document = Document(tmp_path / "Edited-project.docx")
    assert document.paragraphs[0].text == "Revised project title"
    assert "First edited paragraph." in [paragraph.text for paragraph in document.paragraphs]
    assert len(document.tables) == 1
    body_run = next(run for paragraph in document.paragraphs for run in paragraph.runs if run.text == "First edited paragraph.")
    assert body_run.bold is True and body_run.italic is True
    deck = Presentation(tmp_path / "Edited-project.pptx")
    assert deck.slides[1].shapes.title.text == "Preserved slide"
    workbook = load_workbook(tmp_path / "Edited-project.xlsx")
    assert workbook["Preserved"]["B2"].value == "Kept"
    assert workbook["Preserved"]["B3"].value == "=SUM(B2:B2)"
    assert (tmp_path / "Edited-project.pdf").stat().st_size > 500
