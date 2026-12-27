"""Editable office document generation from structured AI content."""
from __future__ import annotations

import base64
import io
import json
import re
from copy import copy
import tempfile
import zipfile
from pathlib import Path

from PIL import Image, ImageOps
from typing import Any

from docx import Document
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.enum.section import WD_ORIENT
from docx.shared import RGBColor as DocxRGBColor, Inches as DocxInches
import openpyxl
from openpyxl import Workbook
from openpyxl.chart import BarChart, LineChart, PieChart, Reference
from openpyxl.styles import Font, PatternFill
from pptx import Presentation
from pptx.chart.data import CategoryChartData
from pptx.enum.text import PP_ALIGN, MSO_AUTO_SIZE
from pptx.enum.shapes import MSO_SHAPE, MSO_CONNECTOR
from pptx.enum.chart import XL_CHART_TYPE, XL_LEGEND_POSITION
from pptx.util import Inches, Pt
from pptx.dml.color import RGBColor
from reportlab.lib.pagesizes import A4
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.lib.styles import getSampleStyleSheet
from reportlab.lib import colors
from reportlab.platypus import Image as PdfImage, Paragraph, SimpleDocTemplate, Spacer, Table, TableStyle


def _safe_name(value: str) -> str:
    cleaned = re.sub(r"[^a-zA-Z0-9._-]+", "-", value.strip()).strip("-")
    return (cleaned or "nexora-project")[:64]


def _safe_hex(value: Any, fallback: str) -> str:
    candidate = str(value or "").strip().lstrip("#").upper()
    return candidate if re.fullmatch(r"[0-9A-F]{6}", candidate) else fallback


def _rgb(value: str) -> RGBColor:
    return RGBColor.from_string(value)


def _source_author_label(source: dict[str, Any]) -> str:
    authors = source.get("authors") or []
    names = [str(name).strip() for name in authors if str(name).strip()]
    if not names:
        return str(source.get("title") or "Untitled")[:40]
    surnames = [name.split()[-1] for name in names]
    if len(surnames) == 1:
        return surnames[0]
    if len(surnames) == 2:
        return f"{surnames[0]} & {surnames[1]}"
    return f"{surnames[0]} et al."


def _format_in_text_citation(source: dict[str, Any], style: str, index: int) -> str:
    if style == "numeric":
        return f"[{index}]"
    author = _source_author_label(source)
    year = str(source.get("year") or "n.d.")
    if style == "mla":
        return f"({author})"
    return f"({author}, {year})" if style == "apa" else f"({author} {year})"


def _format_reference(source: dict[str, Any], style: str, index: int) -> str:
    authors = ", ".join(source.get("authors") or []) or "Author not listed"
    title = str(source.get("title") or "Untitled")
    year = str(source.get("year") or "n.d.")
    venue = str(source.get("containerTitle") or source.get("publisher") or "Publication metadata")
    doi_url = str(source.get("url") or "")
    if style == "numeric":
        return f"[{index}] {authors}. {title}. {venue}. {year}. {doi_url}"
    if style == "mla":
        return f'{authors}. "{title}." {venue}, {year}, {doi_url}.'
    if style == "chicago":
        return f'{authors}. "{title}." {venue} ({year}). {doi_url}.'
    return f"{authors} ({year}). {title}. {venue}. {doi_url}"


def _replace_inline_citations(value: str, sources: list[dict[str, Any]], style: str) -> str:
    by_doi = {str(source.get("doi", "")).lower(): (source, index) for index, source in enumerate(sources, start=1)}
    pattern = re.compile(r"\{\{cite:(10\.[0-9]{4,9}/[^}\s]{1,180})\}\}", re.IGNORECASE)
    def replace(match: re.Match[str]) -> str:
        found = by_doi.get(match.group(1).lower())
        if not found:
            return "(source unavailable)"
        source, index = found
        return _format_in_text_citation(source, style, index)
    return pattern.sub(replace, value)




def _set_pptx_cell_borders(cell, color: str) -> None:
    from pptx.oxml.xmlchemy import OxmlElement
    from pptx.oxml.ns import qn
    tc_pr = cell._tc.get_or_add_tcPr()
    for edge in ("lnL", "lnR", "lnT", "lnB"):
        line = tc_pr.find(qn("a:" + edge))
        if line is None:
            line = OxmlElement("a:" + edge)
            tc_pr.append(line)
        line.set("w", "9525")
        solid_fill = line.find(qn("a:solidFill"))
        if solid_fill is None:
            solid_fill = OxmlElement("a:solidFill")
            line.append(solid_fill)
        srgb = solid_fill.find(qn("a:srgbClr"))
        if srgb is None:
            srgb = OxmlElement("a:srgbClr")
            solid_fill.append(srgb)
        srgb.set("val", color)

def _set_docx_cell_shading(cell, fill: str) -> None:
    from docx.oxml import OxmlElement
    from docx.oxml.ns import qn
    tc_pr = cell._tc.get_or_add_tcPr()
    shading = tc_pr.find(qn("w:shd"))
    if shading is None:
        shading = OxmlElement("w:shd")
        tc_pr.append(shading)
    shading.set(qn("w:fill"), fill)


def _set_docx_table_borders(table, color: str) -> None:
    from docx.oxml import OxmlElement
    from docx.oxml.ns import qn
    tbl_pr = table._tbl.tblPr
    borders = tbl_pr.first_child_found_in("w:tblBorders")
    if borders is None:
        borders = OxmlElement("w:tblBorders")
        tbl_pr.append(borders)
    for edge in ("top", "left", "bottom", "right", "insideH", "insideV"):
        tag = "w:" + edge
        element = borders.find(qn(tag))
        if element is None:
            element = OxmlElement(tag)
            borders.append(element)
        element.set(qn("w:val"), "single")
        element.set(qn("w:sz"), "4")
        element.set(qn("w:space"), "0")
        element.set(qn("w:color"), color)


def _add_page_number(paragraph) -> None:
    from docx.oxml import OxmlElement
    from docx.oxml.ns import qn
    run = paragraph.add_run()
    begin = OxmlElement("w:fldChar")
    begin.set(qn("w:fldCharType"), "begin")
    instruction = OxmlElement("w:instrText")
    instruction.set(qn("xml:space"), "preserve")
    instruction.text = " PAGE "
    separate = OxmlElement("w:fldChar")
    separate.set(qn("w:fldCharType"), "separate")
    displayed = OxmlElement("w:t")
    displayed.text = "1"
    end = OxmlElement("w:fldChar")
    end.set(qn("w:fldCharType"), "end")
    run._r.extend([begin, instruction, separate, displayed, end])



def _image_payload_bytes(data_uri: str, crop: bool = False) -> bytes:
    if not isinstance(data_uri, str) or not data_uri.startswith("data:image/"):
        raise ValueError("Office image payload must be an image data URI")
    header, separator, encoded = data_uri.partition(",")
    if not separator or header not in ("data:image/jpeg;base64", "data:image/png;base64"):
        raise ValueError("Office image must be JPEG or PNG")
    if len(encoded) > 520_000:
        raise ValueError("Office image exceeds the 380 KB encoded limit")
    try:
        raw = base64.b64decode(encoded, validate=True)
        with Image.open(io.BytesIO(raw)) as source:
            if source.format not in ("JPEG", "PNG") or source.width < 1 or source.height < 1 or source.width * source.height > 20_000_000:
                raise ValueError("Office image dimensions or format are not supported")
            source.load()
            image = ImageOps.exif_transpose(source)
            resampling = getattr(Image, "Resampling", Image).LANCZOS
            if crop:
                image = ImageOps.fit(image, (1600, 900), method=resampling)
            else:
                image.thumbnail((1800, 1800), resampling)
            output = io.BytesIO()
            if image.mode not in ("RGB", "RGBA"):
                image = image.convert("RGB")
            image.save(output, format="PNG" if image.mode == "RGBA" else "JPEG", quality=86, optimize=True)
            return output.getvalue()
    except Exception as exc:
        if isinstance(exc, ValueError):
            raise
        raise ValueError("Office image data is invalid") from exc


def _normalise_content(data: dict[str, Any], brief: str) -> dict[str, Any]:
    title = str(data.get("title") or "NEXORA AI document").strip()[:180]
    summary = str(data.get("summary") or brief).strip()
    sections = data.get("sections") if isinstance(data.get("sections"), list) else []
    slides = data.get("slides") if isinstance(data.get("slides"), list) else []
    sheets = data.get("sheets") if isinstance(data.get("sheets"), list) else []
    tables = data.get("tables") if isinstance(data.get("tables"), list) else []
    style = data.get("style") if isinstance(data.get("style"), dict) else {}
    raw_page = data.get("pageLayout") if isinstance(data.get("pageLayout"), dict) else {}
    page_layout = {
        "size": raw_page.get("size") if raw_page.get("size") in ("A4", "LETTER") else "A4",
        "orientation": raw_page.get("orientation") if raw_page.get("orientation") in ("portrait", "landscape") else "portrait",
        "margin": raw_page.get("margin") if raw_page.get("margin") in ("narrow", "normal", "wide") else "normal",
        "header": str(raw_page.get("header") or "")[:180],
        "footer": str(raw_page.get("footer") or "")[:180],
        "pageNumbers": bool(raw_page.get("pageNumbers", False)),
    }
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
            raw_runs = item.get("bodyRuns") if isinstance(item.get("bodyRuns"), list) else []
            body_runs = []
            for index, paragraph in enumerate(body_text):
                source_runs = raw_runs[index] if index < len(raw_runs) and isinstance(raw_runs[index], list) else []
                paragraph_style = body_styles[index]
                if not source_runs:
                    source_runs = [{"text": paragraph}]
                normal_runs = []
                for raw_run in source_runs[:50]:
                    if not isinstance(raw_run, dict):
                        continue
                    normal_runs.append({
                        "text": str(raw_run.get("text") or "")[:20000],
                        "bold": bool(raw_run.get("bold", paragraph_style["bold"])),
                        "italic": bool(raw_run.get("italic", paragraph_style["italic"])),
                        "underline": bool(raw_run.get("underline", paragraph_style["underline"])),
                        "fontSize": max(8, min(48, int(raw_run.get("fontSize", paragraph_style["fontSize"]) or paragraph_style["fontSize"]))),
                        "textColor": _safe_hex(raw_run.get("textColor"), paragraph_style["textColor"]),
                    })
                body_runs.append(normal_runs or [{"text": paragraph, "bold": paragraph_style["bold"], "italic": paragraph_style["italic"], "underline": paragraph_style["underline"], "fontSize": paragraph_style["fontSize"], "textColor": paragraph_style["textColor"]}])
            raw_image = item.get("image") if isinstance(item.get("image"), dict) else {}
            image_data = raw_image.get("data") if isinstance(raw_image.get("data"), str) else ""
            normal_sections.append({
                "heading": heading,
                "body": body_text,
                "bodyStyles": body_styles,
                "bodyRuns": body_runs,
                "image": {
                    "data": image_data,
                    "alt": str(raw_image.get("alt") or heading)[:180],
                    "width": max(1.5, min(6.0, float(raw_image.get("width", 4.5) or 4.5))),
                    "alignment": raw_image.get("alignment") if raw_image.get("alignment") in ("left", "center", "right") else "center",
                    "crop": bool(raw_image.get("crop", False)),
                } if image_data else {},
            })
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
                "image": (lambda raw: {
                    "data": raw.get("data", "") if isinstance(raw.get("data"), str) else "",
                    "alt": str(raw.get("alt") or item.get("title") or "Slide image")[:180],
                    "width": max(1.5, min(4.5, float(raw.get("width", 3.8) or 3.8))),
                    "alignment": raw.get("alignment") if raw.get("alignment") in ("left", "center", "right") else "right",
                    "crop": bool(raw.get("crop", False)),
                })(item.get("image") if isinstance(item.get("image"), dict) else {}),
                "table": (lambda raw: {
                    "headers": [str(cell)[:120] for cell in raw.get("headers", [])[:8]],
                    "rows": [[str(cell)[:500] for cell in row[:8]] for row in raw.get("rows", []) if isinstance(row, list)][:20],
                    "headerFill": _safe_hex(raw.get("headerFill"), "4A2870"),
                    "headerTextColor": _safe_hex(raw.get("headerTextColor"), "FFFFFF"),
                    "bandFill": _safe_hex(raw.get("bandFill"), "F3EFF8"),
                    "borderColor": _safe_hex(raw.get("borderColor"), "D8D0E2"),
                    "bandedRows": bool(raw.get("bandedRows", True)),
                })(item.get("table") if isinstance(item.get("table"), dict) else {}),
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
                "elements": [
                    {
                        "type": element.get("type") if element.get("type") in ("text", "rectangle", "ellipse", "line") else "text",
                        "text": str(element.get("text") or "")[:2000],
                        "x": max(0.0, min(12.8, float(element.get("x", 1.0) or 0.0))),
                        "y": max(0.0, min(7.0, float(element.get("y", 1.0) or 0.0))),
                        "width": max(0.3, min(12.8, float(element.get("width", 4.0) or 0.3))),
                        "height": max(0.3, min(7.0, float(element.get("height", 1.0) or 0.3))),
                        "fill": _safe_hex(element.get("fill"), "B88CFF"),
                        "textColor": _safe_hex(element.get("textColor"), "24202A"),
                        "fontSize": max(8, min(72, int(element.get("fontSize", 20) or 20))),
                        "bold": bool(element.get("bold", False)),
                        "alignment": element.get("alignment") if element.get("alignment") in ("left", "center", "right") else "left",
                    }
                    for element in (item.get("elements") if isinstance(item.get("elements"), list) else [])[:40]
                    if isinstance(element, dict)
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
            normal_tables.append({
                "name": str(item.get("name") or "Table")[:120],
                "headers": [str(cell) for cell in headers][:16],
                "rows": [[str(cell) if cell is not None else "" for cell in row[:16]] for row in rows if isinstance(row, list)][:100],
                "headerFill": _safe_hex(item.get("headerFill"), "4A2870"),
                "headerTextColor": _safe_hex(item.get("headerTextColor"), "FFFFFF"),
                "bandedRows": bool(item.get("bandedRows", True)),
                "bandFill": _safe_hex(item.get("bandFill"), "F3EFF8"),
                "borderColor": _safe_hex(item.get("borderColor"), "D8D0E2"),
                "alignment": item.get("alignment") if item.get("alignment") in ("left", "center", "right") else "left",
            })
    raw_sources = data.get("sources") if isinstance(data.get("sources"), list) else []
    normal_sources = []
    seen_dois = set()
    for raw_source in raw_sources[:100]:
        if not isinstance(raw_source, dict):
            continue
        doi = str(raw_source.get("doi") or "").strip().lower()
        if not re.fullmatch(r"10\.[0-9]{4,9}/[^\s]{1,180}", doi) or doi in seen_dois:
            continue
        seen_dois.add(doi)
        normal_sources.append({
            "title": str(raw_source.get("title") or "Untitled")[:400],
            "authors": [str(author)[:100] for author in (raw_source.get("authors") or [])[:8]],
            "year": str(raw_source.get("year") or "")[:8],
            "containerTitle": str(raw_source.get("containerTitle") or "")[:240],
            "publisher": str(raw_source.get("publisher") or "")[:200],
            "doi": doi,
            "url": f"https://doi.org/{doi}",
        })
    citation_style = data.get("citationStyle") if data.get("citationStyle") in ("apa", "mla", "chicago", "numeric") else "apa"
    for section in normal_sections:
        section["body"] = [_replace_inline_citations(paragraph, normal_sources, citation_style) for paragraph in section["body"]]
        for paragraph_runs in section["bodyRuns"]:
            for run in paragraph_runs:
                run["text"] = _replace_inline_citations(run["text"], normal_sources, citation_style)
    for slide in normal_slides:
        slide["bullets"] = [_replace_inline_citations(bullet, normal_sources, citation_style) for bullet in slide["bullets"]]
    for sheet in normal_sheets:
        sheet["rows"] = [
            [_replace_inline_citations(str(cell), normal_sources, citation_style) for cell in row]
            for row in sheet["rows"]
        ]
    for table in normal_tables:
        table["headers"] = [_replace_inline_citations(str(cell), normal_sources, citation_style) for cell in table["headers"]]
        table["rows"] = [
            [_replace_inline_citations(str(cell), normal_sources, citation_style) for cell in row]
            for row in table["rows"]
        ]
    if normal_sources:
        normal_sections = [section for section in normal_sections if section["heading"].strip().lower() not in ("verified references", "references", "проверенные источники", "источники")]
        normal_slides = [slide for slide in normal_slides if not slide["title"].strip().lower().startswith(("references", "источники"))]
        normal_sheets = [sheet for sheet in normal_sheets if sheet["name"].strip().lower() != "sources"]
    return {"title": title, "summary": summary, "sections": normal_sections, "slides": normal_slides, "sheets": normal_sheets, "tables": normal_tables, "sources": normal_sources, "citationStyle": citation_style, "references": [_format_reference(source, citation_style, index) for index, source in enumerate(normal_sources, start=1)], "pageLayout": page_layout, "style": {"bold": bool(style.get("bold", False)), "italic": bool(style.get("italic", False)), "fontSize": max(9, min(18, int(style.get("fontSize", 11) or 11)))}}


def generate_artifacts(*, content: dict[str, Any], formats: list[str], project_name: str, output_dir: Path) -> list[Path]:
    data = _normalise_content(content, project_name)
    base = _safe_name(project_name)
    created: list[Path] = []

    if "DOCX" in formats:
        path = output_dir / f"{base}.docx"
        doc = Document()
        page = data["pageLayout"]
        for section in doc.sections:
            section.orientation = WD_ORIENT.LANDSCAPE if page["orientation"] == "landscape" else WD_ORIENT.PORTRAIT
            if page["size"] == "LETTER":
                width, height = DocxInches(8.5), DocxInches(11)
            else:
                width, height = DocxInches(8.27), DocxInches(11.69)
            if page["orientation"] == "landscape":
                section.page_width, section.page_height = height, width
            else:
                section.page_width, section.page_height = width, height
            margin = DocxInches({"narrow": 0.5, "normal": 1.0, "wide": 1.25}[page["margin"]])
            section.top_margin = section.bottom_margin = margin
            section.left_margin = section.right_margin = margin
            if page["header"]:
                section.header.paragraphs[0].text = page["header"]
            if page["footer"]:
                section.footer.paragraphs[0].text = page["footer"]
            if page["pageNumbers"]:
                _add_page_number(section.footer.paragraphs[0])
        doc.add_heading(data["title"], 0)
        summary_paragraph = doc.add_paragraph()
        summary_run = summary_paragraph.add_run(data["summary"])
        summary_run.bold = data["style"]["bold"]
        summary_run.italic = data["style"]["italic"]
        for section in data["sections"]:
            doc.add_heading(section["heading"], level=1)
            for paragraph_index, paragraph in enumerate(section["body"]):
                paragraph_obj = doc.add_paragraph()
                paragraph_style = section["bodyStyles"][paragraph_index]
                paragraph_runs = section["bodyRuns"][paragraph_index]
                for run_spec in paragraph_runs:
                    run = paragraph_obj.add_run(run_spec["text"])
                    run.bold = run_spec["bold"]
                    run.italic = run_spec["italic"]
                    run.font.size = Pt(run_spec["fontSize"])
                    run.font.underline = run_spec["underline"]
                    run.font.color.rgb = DocxRGBColor.from_string(run_spec["textColor"])
                paragraph_obj.alignment = {
                    "left": WD_ALIGN_PARAGRAPH.LEFT,
                    "center": WD_ALIGN_PARAGRAPH.CENTER,
                    "right": WD_ALIGN_PARAGRAPH.RIGHT,
                    "justify": WD_ALIGN_PARAGRAPH.JUSTIFY,
                }[paragraph_style["alignment"]]
            image_spec = section["image"]
            if image_spec.get("data"):
                image_paragraph = doc.add_paragraph()
                image_paragraph.alignment = {
                    "left": WD_ALIGN_PARAGRAPH.LEFT,
                    "center": WD_ALIGN_PARAGRAPH.CENTER,
                    "right": WD_ALIGN_PARAGRAPH.RIGHT,
                }[image_spec["alignment"]]
                inline_image = image_paragraph.add_run().add_picture(
                    io.BytesIO(_image_payload_bytes(image_spec["data"], image_spec["crop"])),
                    width=DocxInches(image_spec["width"]),
                )
                inline_image._inline.docPr.set("descr", image_spec["alt"])
        for table_data in data["tables"]:
            doc.add_heading(table_data["name"], level=2)
            matrix = ([table_data["headers"]] if table_data["headers"] else []) + table_data["rows"]
            if matrix:
                width = max(len(row) for row in matrix)
                table = doc.add_table(rows=0, cols=width)
                table.style = "Table Grid"
                table.alignment = {"left": WD_ALIGN_PARAGRAPH.LEFT, "center": WD_ALIGN_PARAGRAPH.CENTER, "right": WD_ALIGN_PARAGRAPH.RIGHT}[table_data["alignment"]]
                _set_docx_table_borders(table, table_data["borderColor"])
                for row_index, row in enumerate(matrix):
                    cells = table.add_row().cells
                    for column_index in range(width):
                        value = row[column_index] if column_index < len(row) else ""
                        cells[column_index].text = value
                        for paragraph in cells[column_index].paragraphs:
                            paragraph.alignment = {"left": WD_ALIGN_PARAGRAPH.LEFT, "center": WD_ALIGN_PARAGRAPH.CENTER, "right": WD_ALIGN_PARAGRAPH.RIGHT}[table_data["alignment"]]
                        if row_index == 0 and table_data["headers"]:
                            _set_docx_cell_shading(cells[column_index], table_data["headerFill"])
                            for run in cells[column_index].paragraphs[0].runs:
                                run.bold = True
                                run.font.color.rgb = DocxRGBColor.from_string(table_data["headerTextColor"])
                        elif table_data["bandedRows"] and row_index % 2 == 0:
                            _set_docx_cell_shading(cells[column_index], table_data["bandFill"])
        if data["references"]:
            doc.add_heading("References", level=1)
            for reference in data["references"]:
                doc.add_paragraph(reference)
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
            image_spec = item["image"]
            if image_spec.get("data"):
                image_width = image_spec["width"]
                if image_spec["alignment"] == "left":
                    image_left = Inches(0.8)
                elif image_spec["alignment"] == "center":
                    image_left = Inches(max(0.5, (13.333 - image_width) / 2))
                else:
                    image_left = Inches(max(8.7, 12.5 - image_width))
                picture = slide.shapes.add_picture(
                    io.BytesIO(_image_payload_bytes(image_spec["data"], image_spec["crop"])),
                    image_left, Inches(2.0), width=Inches(image_width),
                )
                picture._element.nvPicPr.cNvPr.set("descr", image_spec["alt"])
            slide_table = item["table"]
            if slide_table["headers"]:
                table_rows = [slide_table["headers"]] + slide_table["rows"]
                table_top = Inches(4.85) if item["charts"] else Inches(2.0)
                table_height = Inches(2.0) if item["charts"] else Inches(4.5)
                table_shape = slide.shapes.add_table(
                    len(table_rows), len(slide_table["headers"]),
                    Inches(0.8), table_top, Inches(8.4), table_height
                )
                ppt_table = table_shape.table
                for row_index, row_values in enumerate(table_rows):
                    for column_index in range(len(slide_table["headers"])):
                        cell = ppt_table.cell(row_index, column_index)
                        cell.text = row_values[column_index] if column_index < len(row_values) else ""
                        cell.fill.solid()
                        if row_index == 0:
                            cell.fill.fore_color.rgb = _rgb(slide_table["headerFill"])
                        elif slide_table["bandedRows"] and row_index % 2 == 0:
                            cell.fill.fore_color.rgb = _rgb(slide_table["bandFill"])
                        else:
                            cell.fill.fore_color.rgb = _rgb("FFFFFF")
                        for paragraph in cell.text_frame.paragraphs:
                            for run in paragraph.runs:
                                run.font.size = Pt(11)
                                run.font.bold = row_index == 0
                                run.font.color.rgb = _rgb(slide_table["headerTextColor"] if row_index == 0 else design["textColor"])
                        _set_pptx_cell_borders(cell, slide_table["borderColor"])
                for row in ppt_table.rows:
                    for cell in row.cells:
                        cell.margin_left = Inches(0.08)
                        cell.margin_right = Inches(0.08)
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
                has_slide_table = bool(item["table"]["headers"] and item["table"]["rows"])
                height = Inches(3.0 if has_slide_table else 4.8)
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
            # Array order is the z-order: later user elements render above earlier ones.
            for element in item.get("elements", []):
                left = Inches(element["x"])
                top = Inches(element["y"])
                width = Inches(min(element["width"], 13.333 - element["x"]))
                height = Inches(min(element["height"], 7.5 - element["y"]))
                if width <= 0 or height <= 0:
                    continue
                element_type = element["type"]
                if element_type == "text":
                    shape = slide.shapes.add_textbox(left, top, width, height)
                    shape.text_frame.word_wrap = True
                    shape.text_frame.auto_size = MSO_AUTO_SIZE.TEXT_TO_FIT_SHAPE
                    shape.text_frame.text = element["text"]
                    for paragraph in shape.text_frame.paragraphs:
                        paragraph.alignment = {"left": PP_ALIGN.LEFT, "center": PP_ALIGN.CENTER, "right": PP_ALIGN.RIGHT}[element["alignment"]]
                        for run in paragraph.runs:
                            run.font.size = Pt(element["fontSize"])
                            run.font.bold = element["bold"]
                            run.font.color.rgb = _rgb(element["textColor"])
                elif element_type == "line":
                    connector = slide.shapes.add_connector(MSO_CONNECTOR.STRAIGHT, left, top, left + width, top + height)
                    connector.line.color.rgb = _rgb(element["fill"])
                    connector.line.width = Pt(2)
                else:
                    shape_type = MSO_SHAPE.RECTANGLE if element_type == "rectangle" else MSO_SHAPE.OVAL
                    shape = slide.shapes.add_shape(shape_type, left, top, width, height)
                    shape.line.color.rgb = _rgb(element["fill"])
                    shape.line.width = Pt(1.5)
                    shape.fill.solid()
                    shape.fill.fore_color.rgb = _rgb(element["fill"])
                    if element["text"]:
                        shape.text_frame.text = element["text"]
                        shape.text_frame.word_wrap = True
                        for paragraph in shape.text_frame.paragraphs:
                            paragraph.alignment = {"left": PP_ALIGN.LEFT, "center": PP_ALIGN.CENTER, "right": PP_ALIGN.RIGHT}[element["alignment"]]
                            for run in paragraph.runs:
                                run.font.size = Pt(element["fontSize"])
                                run.font.bold = element["bold"]
                                run.font.color.rgb = _rgb(element["textColor"])
            if item["notes"]:
                slide.notes_slide.notes_text_frame.text = item["notes"]
        for start in range(0, len(data["references"]), 5):
            reference_slide = deck.slides.add_slide(deck.slide_layouts[1])
            reference_slide.shapes.title.text = "References" if start == 0 else "References (continued)"
            body = reference_slide.placeholders[1].text_frame
            body.clear()
            for reference_index, reference in enumerate(data["references"][start:start + 5]):
                paragraph = body.paragraphs[0] if reference_index == 0 else body.add_paragraph()
                paragraph.text = reference
                paragraph.font.size = Pt(11)
            reference_slide.notes_slide.notes_text_frame.text = f"Citation style: {data['citationStyle']}. Metadata supplied by Crossref; this does not verify peer-review status."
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
        if data["sources"]:
            source_sheet = book.create_sheet(title="Sources")
            source_sheet.append(["Title", "Authors", "Year", "Journal / Publisher", "DOI", "Citation style"])
            for source in data["sources"]:
                source_sheet.append([
                    source["title"],
                    ", ".join(source["authors"]),
                    source["year"],
                    source["containerTitle"] or source["publisher"],
                    source["doi"],
                    data["citationStyle"].upper(),
                ])
            source_sheet.freeze_panes = "A2"
            source_sheet.auto_filter.ref = source_sheet.dimensions
            for column, width in {"A": 48, "B": 32, "C": 10, "D": 28, "E": 32, "F": 16}.items():
                source_sheet.column_dimensions[column].width = width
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
            image_spec = section["image"]
            if image_spec.get("data"):
                pdf_image = PdfImage(
                    io.BytesIO(_image_payload_bytes(image_spec["data"], image_spec["crop"])),
                    width=min(image_spec["width"] * 72, 450),
                )
                pdf_image.hAlign = {"left": "LEFT", "center": "CENTER", "right": "RIGHT"}[image_spec["alignment"]]
                story.extend([pdf_image, Spacer(1, 8)])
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
        if data["references"]:
            story.append(Paragraph("References", styles["Heading2"]))
            for reference in data["references"]:
                safe_reference = reference.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                story.append(Paragraph(safe_reference, styles["BodyText"]))
                story.append(Spacer(1, 4))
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
