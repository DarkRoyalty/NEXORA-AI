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
