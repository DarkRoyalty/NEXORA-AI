import base64
import io
from pathlib import Path

from PIL import Image

from docx import Document
from openpyxl import load_workbook
from pptx import Presentation

from app.generation_pipeline import generate_artifacts


def test_generates_editable_office_files(tmp_path: Path):
    content = {
        "title": "Quarterly plan",
        "summary": "A concise plan for the next quarter.",
        "sections": [{"heading": "Goals", "body": ["Improve onboarding.", "Measure retention."]}],
        "slides": [{"title": "Priority", "bullets": ["Onboarding", "Retention"], "notes": "Speaker note", "design": {"layout": "title_content"}}, {"title": "Revenue", "bullets": [], "design": {"layout": "title_only"}, "charts": [{"type": "bar", "title": "Quarterly revenue", "categories": ["Q1", "Q2", "Q3"], "series": [{"name": "Revenue", "values": [10, 15, 21]}]}], "elements": [{"type": "text", "text": "Editable callout", "x": 2.0, "y": 1.0, "width": 3.0, "height": 0.8, "fontSize": 24, "bold": True}, {"type": "rectangle", "x": 6.0, "y": 1.0, "width": 1.0, "height": 0.6, "fill": "FF0000"}]}],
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
    assert len(deck.slides) == 3
    assert len(deck.slides[2].shapes) >= 2
    editable_chart = next(shape.chart for shape in deck.slides[2].shapes if shape.has_chart)
    assert editable_chart.series[0].name == "Revenue"
    assert list(editable_chart.series[0].values) == [10.0, 15.0, 21.0]
    assert [str(category.label) for category in editable_chart.plots[0].categories] == ["Q1", "Q2", "Q3"]
    freeform = deck.slides[2]
    freeform_text = [shape for shape in freeform.shapes if shape.has_text_frame and shape.text == "Editable callout"]
    assert len(freeform_text) == 1
    assert round(freeform_text[0].left.inches, 1) == 2.0
    assert round(freeform_text[0].width.inches, 1) == 3.0
    assert any(shape.shape_type == 1 for shape in freeform.shapes)
    workbook = load_workbook(tmp_path / "Quarterly-plan.xlsx")
    assert workbook["Metrics"]["A2"].value == "Activation"
    assert (tmp_path / "Quarterly-plan.pdf").stat().st_size > 500
    assert (tmp_path / "Quarterly-plan-bundle.zip").stat().st_size > 100



def test_rebuilds_artifacts_from_user_edited_content(tmp_path: Path):
    edited_content = {
        "title": "Revised project title",
        "summary": "Updated by the user in the NEXORA editor.",
        "sections": [{"heading": "Content", "body": ["First edited paragraph.", "Second edited paragraph."], "bodyStyles": [{"bold": False, "italic": True, "fontSize": 14}, {"bold": True, "italic": False, "fontSize": 18}]}],
        "slides": [{"title": "Preserved slide", "bullets": ["Existing bullet"], "design": {"background": "112233", "titleColor": "FF0000", "textColor": "00AA44", "titleSize": 36, "bodySize": 22}}],
        "sheets": [{"name": "Preserved", "rows": [["Field", "Value", "Date", "Formula"], ["Status", "Kept", "2026-12-27", "SUM(B2:B2)"], ["Total", "42", "", ""]], "cellStyles": [{"cell": "B2", "bold": True, "italic": True, "fontSize": 16, "numberFormat": "0.00", "fillColor": "FFEEDD", "fontColor": "123456", "alignment": "center"}, {"cell": "B3", "dataType": "number", "alignment": "right"}, {"cell": "C2", "dataType": "date"}, {"cell": "D2", "dataType": "formula"}]}],
        "tables": [{"name": "Summary table", "headers": ["Metric", "Value"], "rows": [["Completion", "100%"]]}],
        "style": {"bold": True, "italic": True, "fontSize": 12},
    }
    paths = generate_artifacts(
        content=edited_content,
        formats=["DOCX", "PPTX", "XLSX", "PDF"],
        project_name="Edited project",
        output_dir=tmp_path,
    )
    assert len(paths) == 4
    document = Document(tmp_path / "Edited-project.docx")
    assert document.paragraphs[0].text == "Revised project title"
    assert "First edited paragraph." in [paragraph.text for paragraph in document.paragraphs]
    assert len(document.tables) == 1
    body_runs = {
        run.text: run
        for paragraph in document.paragraphs
        for run in paragraph.runs
    }
    first_run = body_runs["First edited paragraph."]
    second_run = body_runs["Second edited paragraph."]
    assert first_run.bold is False and first_run.italic is True
    assert first_run.font.size.pt == 14
    assert second_run.bold is True and second_run.italic is False
    assert second_run.font.size.pt == 18
    deck = Presentation(tmp_path / "Edited-project.pptx")
    edited_slide = deck.slides[1]
    assert edited_slide.shapes.title.text == "Preserved slide"
    assert str(edited_slide.background.fill.fore_color.rgb) == "112233"
    title_run = edited_slide.shapes.title.text_frame.paragraphs[0].runs[0]
    assert title_run.font.size.pt == 36
    assert str(title_run.font.color.rgb) == "FF0000"
    body_run = edited_slide.placeholders[1].text_frame.paragraphs[0].runs[0]
    assert body_run.font.size.pt == 22
    assert str(body_run.font.color.rgb) == "00AA44"
    workbook = load_workbook(tmp_path / "Edited-project.xlsx")
    assert workbook["Preserved"]["B2"].value == "Kept"
    assert workbook["Preserved"]["B3"].value == 42
    assert workbook["Preserved"].freeze_panes == "A2"
    assert workbook["Preserved"].auto_filter.ref == "A1:D3"
    assert workbook["Preserved"]["A1"].font.bold is True
    styled_cell = workbook["Preserved"]["B2"]
    assert styled_cell.font.bold is True and styled_cell.font.italic is True
    assert styled_cell.font.sz == 16
    assert styled_cell.font.color.rgb == "00123456"
    assert styled_cell.fill.fgColor.rgb == "00FFEEDD"
    assert styled_cell.number_format == "0.00"
    assert styled_cell.alignment.horizontal == "center"
    assert workbook["Preserved"]["C2"].value.year == 2026
    assert workbook["Preserved"]["D2"].value == "=SUM(B2:B2)"
    assert (tmp_path / "Edited-project.pdf").stat().st_size > 500



def test_generates_editable_xlsx_charts(tmp_path: Path):
    content = {
        "title": "Chart workbook",
        "summary": "Workbook with editable chart data.",
        "sheets": [{
            "name": "Sales",
            "rows": [["Month", "Revenue", "Costs"], ["Jan", "10", "4"], ["Feb", "15", "6"], ["Mar", "21", "9"]],
            "charts": [{
                "type": "bar", "title": "Revenue by month", "categoryColumn": "A",
                "valueColumns": ["B", "C"], "headerRow": 1, "firstDataRow": 2, "lastDataRow": 4
            }]
        }]
    }
    generate_artifacts(content=content, formats=["XLSX"], project_name="Chart workbook", output_dir=tmp_path)
    workbook = load_workbook(tmp_path / "Chart-workbook.xlsx")
    charts = workbook["Sales"]._charts
    assert len(charts) == 1
    assert charts[0].type == "col"  # openpyxl stores vertical bar charts as column charts
    assert len(charts[0].series) == 2


def test_generates_rich_docx_paragraph_and_pptx_slide_formatting(tmp_path: Path):
    content = {
        "title": "Formatted office",
        "summary": "Formatting coverage",
        "sections": [{
            "heading": "Body",
            "body": ["Centered colored text", "Justified underlined text"],
            "bodyStyles": [
                {"bold": True, "italic": True, "fontSize": 16, "textColor": "AA22CC", "alignment": "center"},
                {"underline": True, "textColor": "1166AA", "alignment": "justify"},
            ],
        }],
        "slides": [{
            "title": "Styled slide",
            "bullets": ["First point", "Second point"],
            "design": {
                "titleItalic": True,
                "bodyBold": True,
                "bodyItalic": True,
                "titleAlignment": "center",
                "bodyAlignment": "right",
            },
        }],
    }
    generate_artifacts(content=content, formats=["DOCX", "PPTX"], project_name="Formatted office", output_dir=tmp_path)

    document = Document(tmp_path / "Formatted-office.docx")
    first = next(paragraph for paragraph in document.paragraphs if paragraph.text == "Centered colored text")
    second = next(paragraph for paragraph in document.paragraphs if paragraph.text == "Justified underlined text")
    assert first.alignment == 1
    assert first.runs[0].bold and first.runs[0].italic
    assert str(first.runs[0].font.color.rgb) == "AA22CC"
    assert second.alignment == 3
    assert second.runs[0].underline is True
    assert str(second.runs[0].font.color.rgb) == "1166AA"

    deck = Presentation(tmp_path / "Formatted-office.pptx")
    slide = deck.slides[1]
    title_paragraph = slide.shapes.title.text_frame.paragraphs[0]
    assert title_paragraph.alignment == 2
    assert title_paragraph.runs[0].font.italic is True
    body = slide.placeholders[1].text_frame.paragraphs
    assert body[0].alignment == 3
    assert body[0].runs[0].font.bold is True
    assert body[0].runs[0].font.italic is True


def test_generates_docx_page_layout_headers_numbers_and_styled_tables(tmp_path: Path):
    content = {
        "title": "Operations handbook",
        "summary": "Layout and table style test",
        "pageLayout": {
            "size": "A4",
            "orientation": "landscape",
            "margin": "narrow",
            "header": "NEXORA • INTERNAL",
            "footer": "Confidential",
            "pageNumbers": True,
        },
        "tables": [{
            "name": "Status",
            "headers": ["Area", "Status"],
            "rows": [["Design", "Ready"], ["Backend", "In progress"], ["Mobile", "Review"]],
            "headerFill": "3D245F",
            "headerTextColor": "FFFFFF",
            "bandedRows": True,
            "bandFill": "EEE8F8",
            "borderColor": "A18ABF",
            "alignment": "center",
        }],
    }
    generate_artifacts(content=content, formats=["DOCX"], project_name="Operations handbook", output_dir=tmp_path)
    document = Document(tmp_path / "Operations-handbook.docx")
    section = document.sections[0]
    assert section.orientation == 1
    assert section.page_width > section.page_height
    assert round(section.left_margin.inches, 1) == 0.5
    assert section.header.paragraphs[0].text == "NEXORA • INTERNAL"
    assert "Confidential" in section.footer.paragraphs[0].text
    assert len(document.tables) == 1
    table = document.tables[0]
    assert table.alignment == 1
    header_shading = table.rows[0].cells[0]._tc.tcPr.find("{http://schemas.openxmlformats.org/wordprocessingml/2006/main}shd")
    band_shading = table.rows[2].cells[0]._tc.tcPr.find("{http://schemas.openxmlformats.org/wordprocessingml/2006/main}shd")
    assert header_shading is not None and header_shading.get("{http://schemas.openxmlformats.org/wordprocessingml/2006/main}fill") == "3D245F"
    assert band_shading is not None and band_shading.get("{http://schemas.openxmlformats.org/wordprocessingml/2006/main}fill") == "EEE8F8"
    assert table.rows[0].cells[0].paragraphs[0].runs[0].bold is True
    assert str(table.rows[0].cells[0].paragraphs[0].runs[0].font.color.rgb) == "FFFFFF"


def test_generates_native_editable_powerpoint_table(tmp_path: Path):
    content = {
        "title": "Project status",
        "summary": "Table test",
        "slides": [{
            "title": "Delivery status",
            "bullets": ["Current delivery overview"],
            "table": {
                "headers": ["Workstream", "Status", "Owner"],
                "rows": [["Mobile", "Ready", "Team A"], ["Backend", "Review", "Team B"]],
                "headerFill": "3D245F",
                "headerTextColor": "FFFFFF",
                "bandFill": "EEE8F8",
                "borderColor": "A18ABF",
                "bandedRows": True,
            },
        }],
    }
    generate_artifacts(content=content, formats=["PPTX"], project_name="Project status", output_dir=tmp_path)
    deck = Presentation(tmp_path / "Project-status.pptx")
    slide = deck.slides[1]
    table_shape = next(shape for shape in slide.shapes if shape.has_table)
    table = table_shape.table
    assert len(table.rows) == 3
    assert len(table.columns) == 3
    assert table.cell(0, 0).text == "Workstream"
    assert table.cell(1, 1).text == "Ready"
    assert str(table.cell(0, 0).fill.fore_color.rgb) == "3D245F"
    assert str(table.cell(2, 0).fill.fore_color.rgb) == "EEE8F8"
    assert str(table.cell(0, 0).text_frame.paragraphs[0].runs[0].font.color.rgb) == "FFFFFF"
    border = table.cell(0, 0)._tc.tcPr.find("{http://schemas.openxmlformats.org/drawingml/2006/main}lnL")
    assert border is not None


def _test_image_data_uri() -> str:
    output = io.BytesIO()
    Image.new("RGB", (640, 420), (120, 70, 180)).save(output, format="JPEG", quality=80)
    return "data:image/jpeg;base64," + base64.b64encode(output.getvalue()).decode("ascii")


def test_embeds_uploaded_images_in_docx_and_pptx(tmp_path: Path):
    image = _test_image_data_uri()
    content = {
        "title": "Visual report",
        "summary": "Image embedding test",
        "sections": [{
            "heading": "Reference image",
            "body": ["Image should appear after this paragraph."],
            "image": {"data": image, "alt": "Purple reference", "width": 3.2, "alignment": "center"},
        }],
        "slides": [{
            "title": "Visual slide",
            "bullets": ["Image stays editable as a picture object."],
            "image": {"data": image, "alt": "Slide reference", "width": 3.4, "alignment": "right"},
        }],
    }
    generate_artifacts(content=content, formats=["DOCX", "PPTX", "PDF"], project_name="Visual report", output_dir=tmp_path)
    document = Document(tmp_path / "Visual-report.docx")
    assert len(document.inline_shapes) == 1
    assert round(document.inline_shapes[0].width.inches, 1) == 3.2
    deck = Presentation(tmp_path / "Visual-report.pptx")
    slide = deck.slides[1]
    pictures = [shape for shape in slide.shapes if shape.shape_type == 13]
    assert len(pictures) == 1
    assert round(pictures[0].width.inches, 1) == 3.4
    assert pictures[0]._element.nvPicPr.cNvPr.get("descr") == "Slide reference"
    pdf_bytes = (tmp_path / "Visual-report.pdf").read_bytes()
    assert b"/Subtype /Image" in pdf_bytes



def test_generates_docx_with_multiple_formatted_runs_in_one_paragraph(tmp_path: Path):
    content = {
        "title": "Rich text",
        "summary": "Mixed formatting",
        "sections": [{
            "heading": "Inline styles",
            "body": ["Bold and regular text"],
            "bodyStyles": [{"alignment": "left", "fontSize": 12}],
            "bodyRuns": [[
                {"text": "Bold", "bold": True, "fontSize": 16, "textColor": "AA22CC"},
                {"text": " and "},
                {"text": "regular", "italic": True, "underline": True, "fontSize": 11, "textColor": "1166AA"},
            ]],
        }],
    }
    generate_artifacts(content=content, formats=["DOCX"], project_name="Rich text", output_dir=tmp_path)
    document = Document(tmp_path / "Rich-text.docx")
    paragraph = next(p for p in document.paragraphs if p.text == "Bold and regular")
    assert len(paragraph.runs) == 3
    assert paragraph.runs[0].bold is True
    assert paragraph.runs[0].font.size.pt == 16
    assert str(paragraph.runs[0].font.color.rgb) == "AA22CC"
    assert paragraph.runs[1].text == " and "
    assert paragraph.runs[2].italic is True
    assert paragraph.runs[2].underline is True
    assert str(paragraph.runs[2].font.color.rgb) == "1166AA"

def test_research_inline_citations_and_formatted_bibliography_across_office_formats(tmp_path: Path):
    from app.generation_pipeline import _normalise_content, _replace_inline_citations

    source = {
        "title": "A verified research title",
        "authors": ["Ada Lovelace"],
        "year": "2024",
        "containerTitle": "Journal of Tests",
        "publisher": "Example Publisher",
        "doi": "10.1234/example",
        "url": "https://doi.org/10.1234/example",
    }
    marker = "Evidence supports this result. {{cite:10.1234/example}}"
    content = {
        "title": "Research report",
        "summary": "A source-backed summary.",
        "citationStyle": "apa",
        "sources": [source],
        "sections": [{"heading": "Evidence", "body": [marker]}],
        "slides": [{"title": "Findings", "bullets": [marker]}],
        "sheets": [{"name": "Data", "rows": [["Metric", "Value"], ["Evidence", marker]]}],
        "tables": [],
    }

    assert _replace_inline_citations(marker, [source], "apa").endswith("(Lovelace, 2024)")
    assert _replace_inline_citations(marker, [source], "mla").endswith("(Lovelace)")
    assert _replace_inline_citations(marker, [source], "chicago").endswith("(Lovelace 2024)")
    assert _replace_inline_citations(marker, [source], "numeric").endswith("[1]")
    normal = _normalise_content(content, "Research report")
    assert normal["sections"][0]["body"][0].endswith("(Lovelace, 2024)")
    assert normal["slides"][0]["bullets"][0].endswith("(Lovelace, 2024)")
    assert "Ada Lovelace (2024)." in normal["references"][0]

    paths = generate_artifacts(
        content=content,
        formats=["DOCX", "PPTX", "XLSX", "PDF"],
        project_name="Research report",
        output_dir=tmp_path,
    )
    docx_path = next(path for path in paths if path.suffix == ".docx")
    doc = Document(docx_path)
    doc_text = "\\n".join(paragraph.text for paragraph in doc.paragraphs)
    assert "(Lovelace, 2024)" in doc_text
    assert "References" in doc_text
    assert "https://doi.org/10.1234/example" in doc_text

    pptx_path = next(path for path in paths if path.suffix == ".pptx")
    deck = Presentation(pptx_path)
    slide_text = [" ".join(shape.text for shape in slide.shapes if shape.has_text_frame) for slide in deck.slides]
    assert any("(Lovelace, 2024)" in value for value in slide_text)
    assert any("References" in value and "https://doi.org/10.1234/example" in value for value in slide_text)

    xlsx_path = next(path for path in paths if path.suffix == ".xlsx")
    workbook = load_workbook(xlsx_path, data_only=False)
    assert "Sources" in workbook.sheetnames
    assert workbook["Sources"]["E2"].value == "10.1234/example"
    assert workbook["Sources"]["F2"].value == "APA"
    assert workbook["Data"]["B2"].value.endswith("(Lovelace, 2024)")

def test_preserves_authored_references_when_no_verified_sources_are_attached():
    from app.generation_pipeline import _normalise_content

    normalized = _normalise_content({
        "title": "Notes",
        "summary": "",
        "sections": [{"heading": "References", "body": ["A manually supplied reference."]}],
        "slides": [{"title": "References", "bullets": ["A manually supplied slide reference."]}],
        "sheets": [{"name": "Sources", "rows": [["Manual source"]]}],
    }, "Notes")
    assert normalized["sections"][0]["body"] == ["A manually supplied reference."]
    assert normalized["slides"][0]["bullets"] == ["A manually supplied slide reference."]
    assert normalized["sheets"][0]["rows"] == [["Manual source"]]

