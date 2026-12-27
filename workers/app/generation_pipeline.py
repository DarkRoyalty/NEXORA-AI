"""Editable office document generation from structured AI content."""
from __future__ import annotations

import json
import re
from copy import copy
import tempfile
import zipfile
from pathlib import Path
from typing import Any

from docx import Document
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.shared import RGBColor as DocxRGBColor
import openpyxl
from openpyxl import Workbook
from openpyxl.chart import BarChart, LineChart, PieChart, Reference
from openpyxl.styles import Font, PatternFill
from pptx import Presentation
from pptx.chart.data import CategoryChartData
from pptx.enum.text import PP_ALIGN
from pptx.enum.chart import XL_CHART_TYPE, XL_LEGEND_POSITION
from pptx.util import Inches, Pt
from pptx.dml.color import RGBColor
from reportlab.lib.pagesizes import A4
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.lib.styles import getSampleStyleSheet
from reportlab.lib import colors
from reportlab.platypus import Paragraph, SimpleDocTemplate, Spacer, Table, TableStyle


def _safe_name(value: str) -> str:
    cleaned = re.sub(r"[^a-zA-Z0-9._-]+", "-", value.strip()).strip("-")
    return (cleaned or "nexora-project")[:64]


def _safe_hex(value: Any, fallback: str) -> str:
    candidate = str(value or "").strip().lstrip("#").upper()
    return candidate if re.fullmatch(r"[0-9A-F]{6}", candidate) else fallback


def _rgb(value: str) -> RGBColor:
    return RGBColor.from_string(value)


def _normalise_content(data: dict[str, Any], brief: str) -> dict[str, Any]:
    title = str(data.get("title") or "NEXORA AI document").strip()[:180]
    summary = str(data.get("summary") or brief).strip()
    sections = data.get("sections") if isinstance(data.get("sections"), list) else []
    slides = data.get("slides") if isinstance(data.get("slides"), list) else []
    sheets = data.get("sheets") if isinstance(data.get("sheets"), list) else []
    tables = data.get("tables") if isinstance(data.get("tables"), list) else []
    style = data.get("style") if isinstance(data.get("style"), dict) else {}
    normal_sections = []
    for item in sections:
        if isinstance(item, dict):
            heading = str(item.get("heading") or "Section")[:180]
            body = item.get("body") or []
            if isinstance(body, str):
                body = [body]
            body_text = [str(x) for x in body if x is not None]
            raw_styles = item.get("bodyStyles") if isinstance(item.get("bodyStyles"), list) else []
            body_styles = []
            for index in range(len(body_text)):
                raw_style = raw_styles[index] if index < len(raw_styles) and isinstance(raw_styles[index], dict) else {}
                body_styles.append({
                    "bold": bool(raw_style.get("bold", style.get("bold", False))),
                    "italic": bool(raw_style.get("italic", style.get("italic", False))),
                    "fontSize": max(9, min(24, int(raw_style.get("fontSize", style.get("fontSize", 11)) or 11))),
                    "textColor": _safe_hex(raw_style.get("textColor"), "24202A"),
                    "alignment": raw_style.get("alignment") if raw_style.get("alignment") in ("left", "center", "right", "justify") else "left",
                    "underline": bool(raw_style.get("underline", False)),
                })
            normal_sections.append({"heading": heading, "body": body_text, "bodyStyles": body_styles})
    normal_slides = []
    for item in slides:
        if isinstance(item, dict):
            raw_design = item.get("design") if isinstance(item.get("design"), dict) else {}
            normal_slides.append({
                "title": str(item.get("title") or title)[:180],
                "bullets": [str(x) for x in (item.get("bullets") or [])][:12],
                "notes": str(item.get("notes") or ""),
                "design": {
                    "background": _safe_hex(raw_design.get("background"), "F4F0FF"),
                    "titleColor": _safe_hex(raw_design.get("titleColor"), "4A2870"),
                    "textColor": _safe_hex(raw_design.get("textColor"), "24202A"),
                    "titleSize": max(18, min(48, int(raw_design.get("titleSize", 28) or 28))),
                    "bodySize": max(12, min(32, int(raw_design.get("bodySize", 18) or 18))),
                    "titleItalic": bool(raw_design.get("titleItalic", False)),
                    "bodyBold": bool(raw_design.get("bodyBold", False)),
                    "bodyItalic": bool(raw_design.get("bodyItalic", False)),
                    "titleAlignment": raw_design.get("titleAlignment") if raw_design.get("titleAlignment") in ("left", "center", "right") else "left",
                    "bodyAlignment": raw_design.get("bodyAlignment") if raw_design.get("bodyAlignment") in ("left", "center", "right") else "left",
                    "layout": raw_design.get("layout") if raw_design.get("layout") in ("title_content", "title_only", "section_header", "blank") else "title_content",
                },
                "charts": [
                    {
                        "type": chart.get("type") if chart.get("type") in ("bar", "line", "pie") else "bar",
                        "title": str(chart.get("title") or "Chart")[:120],
                        "categories": [str(value)[:80] for value in chart.get("categories", [])[:20]],
                        "series": [
                            {"name": str(series.get("name") or "Series")[:80],
                             "values": [float(value) for value in series.get("values", [])[:20]]}
                            for series in chart.get("series", [])[:6]
                            if isinstance(series, dict) and isinstance(series.get("values"), list)
                        ][:6],
                    }
                    for chart in (item.get("charts") if isinstance(item.get("charts"), list) else [])[:4]
                    if isinstance(chart, dict) and isinstance(chart.get("categories"), list)
                ],
            })
    normal_sheets = []
    for item in sheets:
        if isinstance(item, dict):
            rows = item.get("rows") if isinstance(item.get("rows"), list) else []
            raw_cell_styles = item.get("cellStyles") if isinstance(item.get("cellStyles"), list) else []
            cell_styles = []
            for raw_cell_style in raw_cell_styles:
                if not isinstance(raw_cell_style, dict):
                    continue
                cell_styles.append({
                    "cell": str(raw_cell_style.get("cell") or "").upper(),
                    "bold": bool(raw_cell_style.get("bold", False)),
                    "italic": bool(raw_cell_style.get("italic", False)),
                    "fontSize": max(8, min(36, int(raw_cell_style.get("fontSize", 11) or 11))),
                    "numberFormat": str(raw_cell_style.get("numberFormat") or "General")[:64],
                    "fillColor": _safe_hex(raw_cell_style.get("fillColor"), "FFFFFF"),
                    "fontColor": _safe_hex(raw_cell_style.get("fontColor"), "24202A"),
                    "alignment": raw_cell_style.get("alignment") if raw_cell_style.get("alignment") in ("left", "center", "right") else "left",
                    "dataType": raw_cell_style.get("dataType") if raw_cell_style.get("dataType") in ("auto", "text", "number", "date", "formula") else "auto",
                })
            normal_sheets.append({
                "name": str(item.get("name") or "Data")[:31],
                "rows": [[str(cell) if cell is not None else "" for cell in row] for row in rows if isinstance(row, list)],
                "cellStyles": cell_styles,
                "charts": [
                    {
                        "type": chart.get("type") if chart.get("type") in ("bar", "line", "pie") else "bar",
                        "title": str(chart.get("title") or "Chart")[:120],
                        "categoryColumn": str(chart.get("categoryColumn") or "A").upper(),
                        "valueColumns": [str(column).upper() for column in chart.get("valueColumns", [])[:6]],
                        "headerRow": int(chart.get("headerRow", 1) or 1),
                        "firstDataRow": int(chart.get("firstDataRow", 2) or 2),
                        "lastDataRow": int(chart.get("lastDataRow", 10) or 10),
                    }
                    for chart in (item.get("charts") if isinstance(item.get("charts"), list) else [])[:4]
                    if isinstance(chart, dict)
                ],
            })
    normal_tables = []
    for item in tables:
        if isinstance(item, dict):
            headers = item.get("headers") if isinstance(item.get("headers"), list) else []
            rows = item.get("rows") if isinstance(item.get("rows"), list) else []
            normal_tables.append({"name": str(item.get("name") or "Table")[:120], "headers": [str(cell) for cell in headers][:16], "rows": [[str(cell) if cell is not None else "" for cell in row[:16]] for row in rows if isinstance(row, list)][:100]})
    return {"title": title, "summary": summary, "sections": normal_sections, "slides": normal_slides, "sheets": normal_sheets, "tables": normal_tables, "style": {"bold": bool(style.get("bold", False)), "italic": bool(style.get("italic", False)), "fontSize": max(9, min(18, int(style.get("fontSize", 11) or 11)))}}


def generate_artifacts(*, content: dict[str, Any], formats: list[str], project_name: str, output_dir: Path) -> list[Path]:
    data = _normalise_content(content, project_name)
    base = _safe_name(project_name)
    created: list[Path] = []

    if "DOCX" in formats:
        path = output_dir / f"{base}.docx"
        doc = Document()
        doc.add_heading(data["title"], 0)
        summary_paragraph = doc.add_paragraph()
        summary_run = summary_paragraph.add_run(data["summary"])
        summary_run.bold = data["style"]["bold"]
        summary_run.italic = data["style"]["italic"]
        for section in data["sections"]:
            doc.add_heading(section["heading"], level=1)
            for paragraph_index, paragraph in enumerate(section["body"]):
                paragraph_obj = doc.add_paragraph()
                run = paragraph_obj.add_run(paragraph)
                paragraph_style = section["bodyStyles"][paragraph_index]
                run.bold = paragraph_style["bold"]
                run.italic = paragraph_style["italic"]
                run.font.size = Pt(paragraph_style["fontSize"])
                run.font.underline = paragraph_style["underline"]
                run.font.color.rgb = DocxRGBColor.from_string(paragraph_style["textColor"])
                paragraph_obj.alignment = {
                    "left": WD_ALIGN_PARAGRAPH.LEFT,
                    "center": WD_ALIGN_PARAGRAPH.CENTER,
                    "right": WD_ALIGN_PARAGRAPH.RIGHT,
                    "justify": WD_ALIGN_PARAGRAPH.JUSTIFY,
                }[paragraph_style["alignment"]]
        for table_data in data["tables"]:
            doc.add_heading(table_data["name"], level=2)
            matrix = ([table_data["headers"]] if table_data["headers"] else []) + table_data["rows"]
            if matrix:
                width = max(len(row) for row in matrix)
                table = doc.add_table(rows=0, cols=width)
                table.style = "Light Shading Accent 1"
                for row_index, row in enumerate(matrix):
                    cells = table.add_row().cells
                    for column_index in range(width):
                        value = row[column_index] if column_index < len(row) else ""
                        cells[column_index].text = value
                        if row_index == 0 and table_data["headers"]:
                            for run in cells[column_index].paragraphs[0].runs:
                                run.bold = True
        doc.save(path)
        created.append(path)

    if "PPTX" in formats:
        path = output_dir / f"{base}.pptx"
        deck = Presentation()
        title_slide = deck.slides.add_slide(deck.slide_layouts[0])
        title_slide.shapes.title.text = data["title"]
        title_slide.placeholders[1].text = data["summary"][:500]
        chart_types = {
            "bar": XL_CHART_TYPE.COLUMN_CLUSTERED,
            "line": XL_CHART_TYPE.LINE_MARKERS,
            "pie": XL_CHART_TYPE.PIE,
        }
        for item in data["slides"]:
            design = item["design"]
            layout_index = {
                "title_content": 1,
                "section_header": 2,
                "title_only": 5,
                "blank": 6,
            }[design["layout"]]
            slide = deck.slides.add_slide(deck.slide_layouts[layout_index])
            slide.background.fill.solid()
            slide.background.fill.fore_color.rgb = _rgb(design["background"])
            title_shape = slide.shapes.title
            if title_shape is not None:
                title_shape.text = item["title"]
                for paragraph in title_shape.text_frame.paragraphs:
                    for run in paragraph.runs:
                        run.font.size = Pt(design["titleSize"])
                        run.font.bold = True
                        run.font.italic = design["titleItalic"]
                        run.font.color.rgb = _rgb(design["titleColor"])
                    paragraph.alignment = {
                        "left": PP_ALIGN.LEFT,
                        "center": PP_ALIGN.CENTER,
                        "right": PP_ALIGN.RIGHT,
                    }[design["titleAlignment"]]
            if design["layout"] in ("title_content", "section_header") and len(item["bullets"]) > 0:
                body_placeholder = next(
                    (placeholder for placeholder in slide.placeholders if placeholder.placeholder_format.idx not in (0,)),
                    None,
                )
                if body_placeholder is not None:
                    frame = body_placeholder.text_frame
                    frame.clear()
                    for index, bullet in enumerate(item["bullets"]):
                        paragraph = frame.paragraphs[0] if index == 0 else frame.add_paragraph()
                        paragraph.text = bullet
                        paragraph.level = 0
                        paragraph.alignment = {
                            "left": PP_ALIGN.LEFT,
                            "center": PP_ALIGN.CENTER,
                            "right": PP_ALIGN.RIGHT,
                        }[design["bodyAlignment"]]
                        for run in paragraph.runs:
                            run.font.size = Pt(design["bodySize"])
                            run.font.bold = design["bodyBold"]
                            run.font.italic = design["bodyItalic"]
                            run.font.color.rgb = _rgb(design["textColor"])
            for chart_index, chart in enumerate(item["charts"]):
                categories = chart["categories"]
                series = chart["series"]
                if not categories or not series or any(len(entry["values"]) != len(categories) for entry in series):
                    continue
                chart_data = CategoryChartData()
                chart_data.categories = categories
                for entry in series:
                    chart_data.add_series(entry["name"], entry["values"])
                left = Inches(1.0)
                top = Inches(1.65 + chart_index * 0.25)
                width = Inches(8.0)
                height = Inches(4.8)
                shape = slide.shapes.add_chart(
                    chart_types[chart["type"]], left, top, width, height, chart_data
                )
                chart_frame = shape.chart
                chart_frame.has_title = True
                chart_frame.chart_title.text_frame.text = chart["title"]
                chart_frame.has_legend = chart["type"] != "pie" or len(series) > 1
                if chart_frame.has_legend:
                    chart_frame.legend.position = XL_LEGEND_POSITION.BOTTOM
                    chart_frame.legend.include_in_layout = False
            if item["notes"]:
                slide.notes_slide.notes_text_frame.text = item["notes"]
        deck.save(path)
        created.append(path)

    if "XLSX" in formats:
        path = output_dir / f"{base}.xlsx"
        book = Workbook()
        book.remove(book.active)
        sheets = data["sheets"] or [{"name": "Overview", "rows": [["Title", data["title"]], ["Summary", data["summary"]]]}]
        for item in sheets:
            sheet = book.create_sheet(title=item["name"] or "Data")
            for row in item["rows"]:
                sheet.append(row)
            for chart_index, chart_spec in enumerate(item.get("charts", [])):
                chart_class = {"bar": BarChart, "line": LineChart, "pie": PieChart}[chart_spec["type"]]
                chart = chart_class()
                chart.title = chart_spec["title"]
                category_column = openpyxl.utils.column_index_from_string(chart_spec["categoryColumn"])
                first_row = chart_spec["firstDataRow"]
                last_row = chart_spec["lastDataRow"]
                categories = Reference(sheet, min_col=category_column, min_row=first_row, max_row=last_row)
                for value_column in chart_spec["valueColumns"]:
                    value_index = openpyxl.utils.column_index_from_string(value_column)
                    values = Reference(sheet, min_col=value_index, min_row=chart_spec["headerRow"], max_row=last_row)
                    chart.add_data(values, titles_from_data=True)
                chart.set_categories(categories)
                if chart_spec["type"] == "bar":
                    chart.type = "col"
                chart.height = 8
                chart.width = 16
                anchor_column = 7 + (chart_index % 2) * 9
                anchor_row = 2 + (chart_index // 2) * 18
                sheet.add_chart(chart, f"{openpyxl.utils.get_column_letter(anchor_column)}{anchor_row}")
            for cell_style in item["cellStyles"]:
                try:
                    cell = sheet[cell_style["cell"]]
                    raw_value = cell.value
                    data_type = cell_style["dataType"]
                    if data_type == "text":
                        cell.value = "" if raw_value is None else str(raw_value)
                        cell.number_format = "@"
                    elif data_type == "number":
                        try:
                            cell.value = float(raw_value) if "." in str(raw_value) else int(raw_value)
                        except (TypeError, ValueError):
                            cell.value = raw_value
                    elif data_type == "formula":
                        formula = str(raw_value or "")
                        cell.value = formula if formula.startswith("=") else f"={formula}" if formula else None
                    elif data_type == "date":
                        from datetime import datetime
                        try:
                            cell.value = datetime.fromisoformat(str(raw_value)).date()
                            cell.number_format = "yyyy-mm-dd"
                        except (TypeError, ValueError):
                            pass
                except (KeyError, ValueError, TypeError):
                    continue
            if sheet.max_row >= 1 and sheet.max_column >= 1:
                sheet.freeze_panes = "A2"
                sheet.auto_filter.ref = sheet.dimensions
                for cell in sheet[1]:
                    header_font = copy(cell.font)
                    header_font.bold = True
                    cell.font = header_font
                for column_cells in sheet.columns:
                    column_letter = column_cells[0].column_letter
                    max_length = max((len(str(cell.value or "")) for cell in column_cells), default=0)
                    sheet.column_dimensions[column_letter].width = min(max(max_length + 2, 10), 42)
            for cell_style in item["cellStyles"]:
                try:
                    cell = sheet[cell_style["cell"]]
                    cell.font = Font(
                        name=cell.font.name,
                        sz=cell_style["fontSize"],
                        bold=cell_style["bold"],
                        italic=cell_style["italic"],
                        color=cell_style["fontColor"],
                    )
                    cell.fill = PatternFill(fill_type="solid", fgColor=cell_style["fillColor"])
                    if cell_style["numberFormat"] != "General":
                        cell.number_format = cell_style["numberFormat"]
                    cell_alignment = copy(cell.alignment)
                    cell_alignment.horizontal = cell_style["alignment"]
                    cell.alignment = cell_alignment
                except (KeyError, ValueError, TypeError):
                    continue
        book.save(path)
        created.append(path)

    if "PDF" in formats:
        path = output_dir / f"{base}.pdf"
        font_path = Path("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf")
        if font_path.exists():
            pdfmetrics.registerFont(TTFont("NexoraUnicode", str(font_path)))
            bold_path = font_path.with_name("DejaVuSans-Bold.ttf")
            italic_path = font_path.with_name("DejaVuSans-Oblique.ttf")
            bold_italic_path = font_path.with_name("DejaVuSans-BoldOblique.ttf")
            if bold_path.exists():
                pdfmetrics.registerFont(TTFont("NexoraUnicode-Bold", str(bold_path)))
            if italic_path.exists():
                pdfmetrics.registerFont(TTFont("NexoraUnicode-Italic", str(italic_path)))
            if bold_italic_path.exists():
                pdfmetrics.registerFont(TTFont("NexoraUnicode-BoldItalic", str(bold_italic_path)))
            pdfmetrics.registerFontFamily(
                "NexoraUnicode",
                normal="NexoraUnicode",
                bold="NexoraUnicode-Bold" if bold_path.exists() else "NexoraUnicode",
                italic="NexoraUnicode-Italic" if italic_path.exists() else "NexoraUnicode",
                boldItalic="NexoraUnicode-BoldItalic" if bold_italic_path.exists() else "NexoraUnicode",
            )
            styles = getSampleStyleSheet()
            for style_name in ("Normal", "BodyText", "Title", "Heading1", "Heading2", "Heading3"):
                styles[style_name].fontName = "NexoraUnicode"
        else:
            styles = getSampleStyleSheet()
        story = [Paragraph(data["title"], styles["Title"]), Spacer(1, 12), Paragraph(data["summary"], styles["BodyText"]), Spacer(1, 12)]
        for section in data["sections"]:
            story.append(Paragraph(section["heading"], styles["Heading2"]))
            for paragraph in section["body"]:
                safe_text = paragraph.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                if data["style"]["bold"]:
                    safe_text = "<b>" + safe_text + "</b>"
                if data["style"]["italic"]:
                    safe_text = "<i>" + safe_text + "</i>"
                story.append(Paragraph(safe_text, styles["BodyText"]))
                story.append(Spacer(1, 6))
        for table_data in data["tables"]:
            story.append(Paragraph(table_data["name"], styles["Heading2"]))
            matrix = ([table_data["headers"]] if table_data["headers"] else []) + table_data["rows"]
            if matrix:
                safe_matrix = [[Paragraph(str(cell).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"), styles["BodyText"]) for cell in row] for row in matrix]
                pdf_table = Table(safe_matrix, repeatRows=1 if table_data["headers"] else 0, hAlign="LEFT")
                pdf_table.setStyle(TableStyle([
                    ("GRID", (0, 0), (-1, -1), 0.4, colors.HexColor("#B8B8C5")),
                    ("BACKGROUND", (0, 0), (-1, 0), colors.HexColor("#EAE7F0")) if table_data["headers"] else ("BACKGROUND", (0, 0), (-1, 0), colors.white),
                    ("VALIGN", (0, 0), (-1, -1), "TOP"),
                    ("LEFTPADDING", (0, 0), (-1, -1), 6),
                    ("RIGHTPADDING", (0, 0), (-1, -1), 6),
                ]))
                story.extend([pdf_table, Spacer(1, 10)])
        SimpleDocTemplate(str(path), pagesize=A4).build(story)
        created.append(path)

    if "ZIP" in formats:
        path = output_dir / f"{base}-bundle.zip"
        with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as archive:
            for item in created:
                archive.write(item, arcname=item.name)
            archive.writestr("content.json", json.dumps(data, ensure_ascii=False, indent=2))
        created.append(path)

    return created
