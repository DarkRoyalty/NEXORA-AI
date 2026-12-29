import asyncio
import json
import os
import re
from datetime import datetime, timezone
import hmac
import hashlib
import mimetypes
import tempfile
import traceback
import logging
from contextlib import asynccontextmanager, suppress
from pathlib import Path

import redis
import httpx
from botocore.exceptions import BotoCoreError, ClientError
from fastapi import FastAPI, Header, HTTPException
from fastapi.responses import StreamingResponse
from urllib.parse import quote
from pydantic import BaseModel

from app.ai_gateway import AIGateway, AISettings, provider_status
from app.artifact_store import create_download_url, delete_artifacts, prepare_verified_artifact_download, upload_artifacts, validate_artifact_key, verify_artifact_integrity
from app.generation_pipeline import generate_artifacts
from app.research_sources import attach_research_sources, search_crossref

REDIS_URL = os.getenv("REDIS_URL", "redis://localhost:6379/0")
QUEUE_KEY = "nexora:jobs"
PROCESSING_QUEUE_KEY = "nexora:jobs:processing"
MAX_JOB_ATTEMPTS = 3
logger = logging.getLogger("nexora.worker")
METRICS_KEY = "nexora:metrics:generation"
DEFAULT_MAX_PROMPT_CHARS = 180_000


def _max_prompt_chars() -> int:
    raw = os.getenv("AI_MAX_PROMPT_CHARS", str(DEFAULT_MAX_PROMPT_CHARS)).strip()
    try:
        value = int(raw)
    except ValueError as exc:
        raise ValueError("AI_MAX_PROMPT_CHARS must be an integer") from exc
    if not 10_000 <= value <= 500_000:
        raise ValueError("AI_MAX_PROMPT_CHARS must be between 10000 and 500000")
    return value


_PERSIST_USAGE_SCRIPT = """
local fields = {'prompt_tokens', 'completion_tokens', 'total_tokens'}
local usage = {}
local changed = false
for i = 1, 3 do
    local present = ARGV[(i - 1) * 2 + 1]
    local value = ARGV[(i - 1) * 2 + 2]
    if present == '1' then
        local total = redis.call('HINCRBY', KEYS[1], fields[i], tonumber(value))
        redis.call('HINCRBY', KEYS[2], 'provider_' .. fields[i], tonumber(value))
        usage[fields[i]] = total
        changed = true
    else
        local existing = redis.call('HGET', KEYS[1], fields[i])
        if existing then usage[fields[i]] = tonumber(existing) end
    end
end
if changed then
    redis.call('HSET', KEYS[1], 'usageAvailable', 'true', 'providerUsage', cjson.encode(usage))
    redis.call('HINCRBY', KEYS[2], 'provider_usage_reports', 1)
elseif not redis.call('HGET', KEYS[1], 'usageAvailable') then
    redis.call('HSET', KEYS[1], 'usageAvailable', 'false', 'providerUsage', '')
end
return changed and 1 or 0
"""


def _persist_provider_usage(job_id: str, usage: dict[str, int] | None) -> None:
    values: list[str] = []
    for field in ("prompt_tokens", "completion_tokens", "total_tokens"):
        present = usage is not None and field in usage
        values.extend(("1" if present else "0", str(usage[field]) if present else "0"))
    redis_client.eval(
        _PERSIST_USAGE_SCRIPT,
        2,
        f"nexora:job:{job_id}",
        METRICS_KEY,
        *values,
    )

redis_client = redis.Redis.from_url(REDIS_URL, decode_responses=True)

def _set_job_state(
    job_id: str,
    status: str,
    message: str,
    *,
    error_code: str | None = None,
    attempt: int | None = None,
) -> None:
    mapping = {"status": status, "message": message}
    if error_code is not None:
        mapping["errorCode"] = error_code
    elif status not in ("failed", "retrying"):
        mapping["errorCode"] = ""
    if attempt is not None:
        mapping["attempt"] = str(attempt)
    redis_client.hset(f"nexora:job:{job_id}", mapping=mapping)
    event = {
        "status": status,
        "message": message,
        "createdAt": datetime.now(timezone.utc).isoformat(),
    }
    if error_code is not None:
        event["errorCode"] = error_code
    if attempt is not None:
        event["attempt"] = attempt
    pipe = redis_client.pipeline()
    pipe.lpush(f"nexora:job:{job_id}:history", json.dumps(event, ensure_ascii=False))
    pipe.ltrim(f"nexora:job:{job_id}:history", 0, 49)
    pipe.execute()


def _mark_current_version(root_project_id: str, version_id: str, version_number: int) -> bool:
    script = """
    local current_number = tonumber(redis.call('HGET', KEYS[1], 'currentVersionNumber') or '0')
    local next_number = tonumber(ARGV[1])
    if next_number >= current_number then
        redis.call('HSET', KEYS[1], 'currentVersionId', ARGV[2], 'currentVersionNumber', ARGV[1])
        return 1
    end
    return 0
    """
    return bool(redis_client.eval(script, 1, f"nexora:project:{root_project_id}", str(version_number), version_id))


def _build_revision_context(source_content: str | None, source_preview: str | None) -> str:
    if source_content:
        return "Existing project version content to revise (JSON):\\n" + source_content[:120000]
    if source_preview:
        return "Existing project version preview to use as revision context (JSON):\\n" + source_preview[:12000]
    return ""

def _build_preview(content: dict) -> dict:
    sections = content.get("sections", []) if isinstance(content.get("sections", []), list) else []
    slides = content.get("slides", []) if isinstance(content.get("slides", []), list) else []
    return {
        "title": str(content.get("title", ""))[:200],
        "summary": str(content.get("summary", ""))[:2500],
        "sections": [
            {
                "heading": str(section.get("heading", ""))[:200],
                "body": [str(paragraph)[:1200] for paragraph in section.get("body", [])[:5]],
            }
            for section in sections[:8] if isinstance(section, dict) and isinstance(section.get("body", []), list)
        ],
        "slides": [
            {
                "title": str(slide.get("title", ""))[:200],
                "bullets": [str(bullet)[:300] for bullet in slide.get("bullets", [])[:6]],
            }
            for slide in slides[:8] if isinstance(slide, dict) and isinstance(slide.get("bullets", []), list)
        ],
    }

SYSTEM_PROMPT = """You are NEXORA AI, a professional office-document author.
Return only a JSON object with keys: title (string), summary (string),
sections (array of {heading:string, body:array of paragraph strings}),
slides (array of {title:string, bullets:array of strings, notes:string}),
sheets (array of {name:string, rows:array of arrays of cell values}).
Create accurate, coherent, useful material based on the user's brief. Never invent
sources, DOI identifiers, quotations, statistics, or citations. If research evidence
is not supplied, clearly qualify uncertain claims and do not fabricate references.
Populate sections for reports, slides for presentations, and sheets for spreadsheets.
Keep the response valid JSON and do not include markdown fences."""


def _validate_edited_content(content: object) -> dict:
    """Validate bounded Office structure, source metadata, and resolvable citation markers."""
    if not isinstance(content, dict) or not isinstance(content.get("title"), str) or not isinstance(content.get("summary"), str):
        raise ValueError("Edited document content is invalid")
    if len(json.dumps(content, ensure_ascii=False)) > 4_000_000:
        raise ValueError("Edited document content is too large")
    limits = {"sections": 100, "slides": 100, "sheets": 30, "tables": 50}
    for key, maximum in limits.items():
        value = content.get(key, [])
        if not isinstance(value, list) or len(value) > maximum:
            raise ValueError(f"Edited document {key} is invalid or exceeds its limit")

    def require_text(value: object, field: str, maximum: int) -> None:
        if not isinstance(value, str) or len(value) > maximum:
            raise ValueError(f"Edited document {field} is invalid")

    image_count = 0

    def validate_image_spec(value: object, field: str, maximum_width: float) -> None:
        nonlocal image_count
        if value is None:
            return
        if not isinstance(value, dict):
            raise ValueError(f"Edited document {field} is invalid")
        data = value.get("data", "")
        if data == "":
            return
        if not isinstance(data, str) or len(data) > 520_000 or not re.fullmatch(r"data:image/(?:jpeg|png);base64,[A-Za-z0-9+/]+={0,2}", data):
            raise ValueError(f"Edited document {field} data is invalid")
        require_text(value.get("alt", ""), f"{field}.alt", 180)
        width = value.get("width", 4.0)
        if isinstance(width, bool) or not isinstance(width, (int, float)) or not 1.5 <= width <= maximum_width:
            raise ValueError(f"Edited document {field} width is invalid")
        if value.get("alignment", "center") not in ("left", "center", "right"):
            raise ValueError(f"Edited document {field} alignment is invalid")
        if "crop" in value and not isinstance(value["crop"], bool):
            raise ValueError(f"Edited document {field} crop option is invalid")
        image_count += 1
        if image_count > 6:
            raise ValueError("Edited document contains too many images")

    page_layout = content.get("pageLayout", {})
    if not isinstance(page_layout, dict):
        raise ValueError("Edited document page layout is invalid")
    if page_layout.get("size", "A4") not in ("A4", "LETTER"):
        raise ValueError("Edited document page size is invalid")
    if page_layout.get("orientation", "portrait") not in ("portrait", "landscape"):
        raise ValueError("Edited document page orientation is invalid")
    if page_layout.get("margin", "normal") not in ("narrow", "normal", "wide"):
        raise ValueError("Edited document page margin is invalid")
    for field in ("header", "footer"):
        if field in page_layout:
            require_text(page_layout[field], f"pageLayout.{field}", 180)
    if "pageNumbers" in page_layout and not isinstance(page_layout["pageNumbers"], bool):
        raise ValueError("Edited document page numbering option is invalid")

    for index, section in enumerate(content.get("sections", [])):
        if not isinstance(section, dict):
            raise ValueError("Edited document section is invalid")
        require_text(section.get("heading", ""), f"sections[{index}].heading", 180)
        body = section.get("body", [])
        if isinstance(body, str):
            body = [body]
        if not isinstance(body, list) or len(body) > 500:
            raise ValueError("Edited document section paragraphs are invalid")
        for paragraph in body:
            require_text(paragraph, f"sections[{index}].body", 20000)
        body_styles = section.get("bodyStyles", [])
        if not isinstance(body_styles, list) or len(body_styles) > len(body):
            raise ValueError("Edited document paragraph styles are invalid")
        validate_image_spec(section.get("image"), f"sections[{index}].image", 6.0)
        body_runs = section.get("bodyRuns", [])
        if not isinstance(body_runs, list) or len(body_runs) > len(body):
            raise ValueError("Edited document rich text paragraphs are invalid")
        for paragraph_runs in body_runs:
            if not isinstance(paragraph_runs, list) or len(paragraph_runs) > 50:
                raise ValueError("Edited document rich text fragments are invalid")
            for run in paragraph_runs:
                if not isinstance(run, dict):
                    raise ValueError("Edited document rich text fragment is invalid")
                require_text(run.get("text", ""), "paragraph fragment text", 20000)
                for flag in ("bold", "italic", "underline"):
                    if flag in run and not isinstance(run[flag], bool):
                        raise ValueError(f"Edited document rich text {flag} is invalid")
                if "fontSize" in run and (isinstance(run["fontSize"], bool) or not isinstance(run["fontSize"], int) or not 8 <= run["fontSize"] <= 48):
                    raise ValueError("Edited document rich text font size is invalid")
                if "textColor" in run and (not isinstance(run["textColor"], str) or not re.fullmatch(r"[0-9A-Fa-f]{6}", run["textColor"])):
                    raise ValueError("Edited document rich text color is invalid")
        for paragraph_style in body_styles:
            if not isinstance(paragraph_style, dict):
                raise ValueError("Edited document paragraph style is invalid")
            if "bold" in paragraph_style and not isinstance(paragraph_style["bold"], bool):
                raise ValueError("Edited document paragraph bold style is invalid")
            if "italic" in paragraph_style and not isinstance(paragraph_style["italic"], bool):
                raise ValueError("Edited document paragraph italic style is invalid")
            if "fontSize" in paragraph_style and (not isinstance(paragraph_style["fontSize"], int) or not 9 <= paragraph_style["fontSize"] <= 24):
                raise ValueError("Edited document paragraph font size is invalid")
            if "textColor" in paragraph_style and (not isinstance(paragraph_style["textColor"], str) or not re.fullmatch(r"[0-9A-Fa-f]{6}", paragraph_style["textColor"])):
                raise ValueError("Edited document paragraph text color is invalid")
            if "alignment" in paragraph_style and paragraph_style["alignment"] not in ("left", "center", "right", "justify"):
                raise ValueError("Edited document paragraph alignment is invalid")
            if "underline" in paragraph_style and not isinstance(paragraph_style["underline"], bool):
                raise ValueError("Edited document paragraph underline style is invalid")

    for index, slide in enumerate(content.get("slides", [])):
        if not isinstance(slide, dict):
            raise ValueError("Edited document slide is invalid")
        require_text(slide.get("title", ""), f"slides[{index}].title", 180)
        bullets = slide.get("bullets", [])
        if not isinstance(bullets, list) or len(bullets) > 12:
            raise ValueError("Edited document slide bullets are invalid")
        for bullet in bullets:
            require_text(bullet, f"slides[{index}].bullets", 2000)
        require_text(slide.get("notes", ""), f"slides[{index}].notes", 12000)
        design = slide.get("design", {})
        if not isinstance(design, dict):
            raise ValueError("Edited slide design is invalid")
        for color_key in ("background", "titleColor", "textColor"):
            if color_key in design and (not isinstance(design[color_key], str) or not re.fullmatch(r"[0-9A-Fa-f]{6}", design[color_key])):
                raise ValueError(f"Edited slide {color_key} is invalid")
        for size_key, minimum, maximum in (("titleSize", 18, 48), ("bodySize", 12, 32)):
            if size_key in design and (isinstance(design[size_key], bool) or not isinstance(design[size_key], int) or not minimum <= design[size_key] <= maximum):
                raise ValueError(f"Edited slide {size_key} is invalid")
        for boolean_key in ("titleItalic", "bodyBold", "bodyItalic"):
            if boolean_key in design and not isinstance(design[boolean_key], bool):
                raise ValueError(f"Edited slide {boolean_key} is invalid")
        for alignment_key in ("titleAlignment", "bodyAlignment"):
            if alignment_key in design and design[alignment_key] not in ("left", "center", "right"):
                raise ValueError(f"Edited slide {alignment_key} is invalid")
        if "layout" in design and design["layout"] not in ("title_content", "title_only", "section_header", "blank"):
            raise ValueError("Edited slide layout is invalid")
        charts = slide.get("charts", [])
        if not isinstance(charts, list) or len(charts) > 4:
            raise ValueError("Edited slide charts are invalid")
        validate_image_spec(slide.get("image"), f"slides[{index}].image", 4.5)
        slide_table = slide.get("table", {})
        if not isinstance(slide_table, dict):
            raise ValueError("Edited slide table is invalid")
        table_headers = slide_table.get("headers", [])
        table_rows = slide_table.get("rows", [])
        if not isinstance(table_headers, list) or len(table_headers) > 8 or not isinstance(table_rows, list) or len(table_rows) > 20:
            raise ValueError("Edited slide table dimensions are invalid")
        if table_rows and not table_headers:
            raise ValueError("Edited slide table rows require headers")
        for cell in table_headers:
            require_text(cell, f"slides[{index}].table.headers", 120)
        for row in table_rows:
            if not isinstance(row, list) or len(row) > 8:
                raise ValueError("Edited slide table row is invalid")
            for cell in row:
                require_text(cell, f"slides[{index}].table.rows", 500)
        for color_key in ("headerFill", "headerTextColor", "bandFill", "borderColor"):
            if color_key in slide_table and (not isinstance(slide_table[color_key], str) or not re.fullmatch(r"[0-9A-Fa-f]{6}", slide_table[color_key])):
                raise ValueError(f"Edited slide table {color_key} is invalid")
        if "bandedRows" in slide_table and not isinstance(slide_table["bandedRows"], bool):
            raise ValueError("Edited slide table banded rows option is invalid")
        for chart in charts:
            if not isinstance(chart, dict) or chart.get("type", "bar") not in ("bar", "line", "pie"):
                raise ValueError("Edited slide chart type is invalid")
            require_text(chart.get("title", "Chart"), f"slides[{index}].chart.title", 120)
            categories = chart.get("categories", [])
            series = chart.get("series", [])
            if not isinstance(categories, list) or not 1 <= len(categories) <= 20 or not isinstance(series, list) or not 1 <= len(series) <= 6:
                raise ValueError("Edited slide chart dimensions are invalid")
            for category in categories:
                require_text(category, f"slides[{index}].chart.categories", 80)
            for entry in series:
                if not isinstance(entry, dict):
                    raise ValueError("Edited slide chart series is invalid")
                require_text(entry.get("name", "Series"), f"slides[{index}].chart.series.name", 80)
                values = entry.get("values", [])
                if not isinstance(values, list) or len(values) != len(categories) or any(
                    isinstance(value, bool) or not isinstance(value, (int, float)) or not __import__("math").isfinite(value)
                    for value in values
                ):
                    raise ValueError("Edited slide chart values are invalid")
        elements = slide.get("elements", [])
        if not isinstance(elements, list) or len(elements) > 40:
            raise ValueError("Edited slide elements are invalid or exceed the layer limit")
        for element in elements:
            if not isinstance(element, dict) or element.get("type", "text") not in ("text", "rectangle", "ellipse", "line"):
                raise ValueError("Edited slide element type is invalid")
            require_text(element.get("text", ""), f"slides[{index}].elements.text", 2000)
            defaults = {"x": 1.0, "y": 1.0, "width": 4.0, "height": 1.0}
            for coordinate, default in defaults.items():
                value = element.get(coordinate, default)
                if isinstance(value, bool) or not isinstance(value, (int, float)) or not __import__("math").isfinite(value):
                    raise ValueError(f"Edited slide element {coordinate} is invalid")
            x, y = element.get("x", 1.0), element.get("y", 1.0)
            width, height = element.get("width", 4.0), element.get("height", 1.0)
            if not 0 <= x <= 12.8 or not 0 <= y <= 7.0:
                raise ValueError("Edited slide element position is outside slide bounds")
            if not 0.3 <= width <= 12.8 or not 0.3 <= height <= 7.0 or x + width > 13.333 or y + height > 7.5:
                raise ValueError("Edited slide element dimensions exceed slide bounds")
            for color_key in ("fill", "textColor"):
                if color_key in element and (not isinstance(element[color_key], str) or not re.fullmatch(r"[0-9A-Fa-f]{6}", element[color_key])):
                    raise ValueError(f"Edited slide element {color_key} is invalid")
            if "fontSize" in element and (isinstance(element["fontSize"], bool) or not isinstance(element["fontSize"], int) or not 8 <= element["fontSize"] <= 72):
                raise ValueError("Edited slide element font size is invalid")
            if "bold" in element and not isinstance(element["bold"], bool):
                raise ValueError("Edited slide element bold option is invalid")
            if element.get("alignment", "left") not in ("left", "center", "right"):
                raise ValueError("Edited slide element alignment is invalid")

    for index, table in enumerate(content.get("tables", [])):
        if not isinstance(table, dict):
            raise ValueError("Edited document table is invalid")
        require_text(table.get("name", "Table"), f"tables[{index}].name", 120)
        headers, rows = table.get("headers", []), table.get("rows", [])
        if not isinstance(headers, list) or len(headers) > 16 or not isinstance(rows, list) or len(rows) > 100:
            raise ValueError("Edited document table dimensions are invalid")
        for cell in headers:
            require_text(cell, f"tables[{index}].headers", 2000)
        for row in rows:
            if not isinstance(row, list) or len(row) > 16:
                raise ValueError("Edited document table row is invalid")
            for cell in row:
                require_text(cell, f"tables[{index}].rows", 4000)

        for color_key in ("headerFill", "headerTextColor", "bandFill", "borderColor"):
            if color_key in table and (not isinstance(table[color_key], str) or not re.fullmatch(r"[0-9A-Fa-f]{6}", table[color_key])):
                raise ValueError(f"Edited document table {color_key} is invalid")
        if "bandedRows" in table and not isinstance(table["bandedRows"], bool):
            raise ValueError("Edited document table banded rows option is invalid")
        if "alignment" in table and table["alignment"] not in ("left", "center", "right"):
            raise ValueError("Edited document table alignment is invalid")

    for index, sheet in enumerate(content.get("sheets", [])):
        if not isinstance(sheet, dict):
            raise ValueError("Edited workbook sheet is invalid")
        require_text(sheet.get("name", "Data"), f"sheets[{index}].name", 31)
        rows = sheet.get("rows", [])
        if not isinstance(rows, list) or len(rows) > 500:
            raise ValueError("Edited workbook rows are invalid")
        for row in rows:
            if not isinstance(row, list) or len(row) > 60:
                raise ValueError("Edited workbook row is invalid")
            for cell in row:
                require_text(cell, f"sheets[{index}].cells", 4000)
        charts = sheet.get("charts", [])
        if not isinstance(charts, list) or len(charts) > 4:
            raise ValueError("Edited workbook charts are invalid")
        for chart in charts:
            if not isinstance(chart, dict) or chart.get("type", "bar") not in ("bar", "line", "pie"):
                raise ValueError("Edited workbook chart type is invalid")
            require_text(chart.get("title", "Chart"), f"sheets[{index}].chart.title", 120)
            category_column = chart.get("categoryColumn", "A")
            value_columns = chart.get("valueColumns", [])
            if not isinstance(category_column, str) or not re.fullmatch(r"[A-Z]{1,2}", category_column):
                raise ValueError("Edited workbook chart category column is invalid")
            def column_number(column: str) -> int:
                result = 0
                for character in column:
                    result = result * 26 + ord(character) - 64
                return result
            if column_number(category_column) > 60 or not isinstance(value_columns, list) or not 1 <= len(value_columns) <= 6:
                raise ValueError("Edited workbook chart columns are invalid")
            for column in value_columns:
                if not isinstance(column, str) or not re.fullmatch(r"[A-Z]{1,2}", column) or column_number(column) > 60:
                    raise ValueError("Edited workbook chart value column is invalid")
            header_row = chart.get("headerRow", 1)
            first_data_row = chart.get("firstDataRow", 2)
            last_data_row = chart.get("lastDataRow", 10)
            if any(isinstance(row, bool) or not isinstance(row, int) for row in (header_row, first_data_row, last_data_row)) or not (1 <= header_row < first_data_row <= last_data_row <= 500):
                raise ValueError("Edited workbook chart row range is invalid")
            if last_data_row > len(rows):
                raise ValueError("Edited workbook chart row range exceeds available sheet data")
            if chart.get("type", "bar") == "pie" and len(value_columns) != 1:
                raise ValueError("Edited workbook pie chart requires exactly one value column")
            category_index = column_number(category_column) - 1
            value_indexes = [column_number(column) - 1 for column in value_columns]
            for row_number in range(first_data_row, last_data_row + 1):
                row = rows[row_number - 1]
                if category_index >= len(row) or not row[category_index].strip():
                    raise ValueError("Edited workbook chart category data is missing")
                for value_index in value_indexes:
                    if value_index >= len(row):
                        raise ValueError("Edited workbook chart value data is missing")
                    try:
                        numeric_value = float(row[value_index].strip())
                    except (TypeError, ValueError):
                        raise ValueError("Edited workbook chart values must be numeric") from None
                    if not __import__("math").isfinite(numeric_value):
                        raise ValueError("Edited workbook chart values must be finite")
        cell_styles = sheet.get("cellStyles", [])
        if not isinstance(cell_styles, list) or len(cell_styles) > 500:
            raise ValueError("Edited workbook cell styles are invalid")
        for cell_style in cell_styles:
            if not isinstance(cell_style, dict):
                raise ValueError("Edited workbook cell style is invalid")
            cell_ref = cell_style.get("cell", "")
            match = re.fullmatch(r"([A-Z]{1,2})([1-9][0-9]{0,2})", cell_ref) if isinstance(cell_ref, str) else None
            if not match:
                raise ValueError("Edited workbook cell reference is invalid")
            column_number = 0
            for character in match.group(1):
                column_number = column_number * 26 + ord(character) - 64
            if column_number > 60 or int(match.group(2)) > 500:
                raise ValueError("Edited workbook cell reference is outside supported grid")
            if "bold" in cell_style and not isinstance(cell_style["bold"], bool):
                raise ValueError("Edited workbook cell bold style is invalid")
            if "italic" in cell_style and not isinstance(cell_style["italic"], bool):
                raise ValueError("Edited workbook cell italic style is invalid")
            if "fontSize" in cell_style and (isinstance(cell_style["fontSize"], bool) or not isinstance(cell_style["fontSize"], int) or not 8 <= cell_style["fontSize"] <= 36):
                raise ValueError("Edited workbook cell font size is invalid")
            if "numberFormat" in cell_style:
                require_text(cell_style["numberFormat"], f"sheets[{index}].numberFormat", 64)
            if "alignment" in cell_style:
                require_text(cell_style["alignment"], f"sheets[{index}].alignment", 8)
                if cell_style["alignment"] not in ("left", "center", "right"):
                    raise ValueError("Invalid cell alignment")
            if "dataType" in cell_style:
                require_text(cell_style["dataType"], f"sheets[{index}].dataType", 16)
                if cell_style["dataType"] not in ("auto", "text", "number", "date", "formula"):
                    raise ValueError("Invalid cell data type")
            for color_key in ("fillColor", "fontColor"):
                if color_key in cell_style and (not isinstance(cell_style[color_key], str) or not re.fullmatch(r"[0-9A-Fa-f]{6}", cell_style[color_key])):
                    raise ValueError(f"Edited workbook {color_key} is invalid")

    sources = content.get("sources", [])
    if not isinstance(sources, list) or len(sources) > 100:
        raise ValueError("Edited document sources are invalid or exceed the limit")
    seen_source_dois = set()
    for source_index, source in enumerate(sources):
        if not isinstance(source, dict):
            raise ValueError("Edited document source record is invalid")
        title = source.get("title", "")
        doi = source.get("doi", "")
        url = source.get("url", "")
        if not isinstance(title, str) or not title.strip() or len(title) > 400:
            raise ValueError("Edited document source title is invalid")
        if not isinstance(doi, str) or not re.fullmatch(r"10\.[0-9]{4,9}/[^\s]{1,180}", doi):
            raise ValueError("Edited document source DOI is invalid")
        if doi.lower() in seen_source_dois:
            raise ValueError("Edited document contains duplicate source DOIs")
        seen_source_dois.add(doi.lower())
        if url != f"https://doi.org/{doi.lower()}":
            raise ValueError("Edited document source URL does not match its DOI")
        authors = source.get("authors", [])
        if not isinstance(authors, list) or len(authors) > 8:
            raise ValueError("Edited document source authors are invalid")
        for author in authors:
            require_text(author, f"sources[{source_index}].author", 100)
        for key, maximum in (("year", 8), ("containerTitle", 240), ("publisher", 200), ("type", 80), ("verificationProvider", 40)):
            if key in source:
                require_text(source[key], f"sources[{source_index}].{key}", maximum)
        if "metadataVerified" in source and not isinstance(source["metadataVerified"], bool):
            raise ValueError("Edited document source metadata flag is invalid")

    citation_style = content.get("citationStyle", "apa")
    if citation_style not in ("apa", "mla", "chicago", "numeric"):
        raise ValueError("Edited document citation style is invalid")
    encoded_content = json.dumps(content, ensure_ascii=False)
    citation_dois = re.findall(r"\{\{cite:(10\.[0-9]{4,9}/[^}\s]{1,180})\}\}", encoded_content, re.IGNORECASE)
    if len(citation_dois) > 200:
        raise ValueError("Edited document contains too many inline citations")
    if any(doi.lower() not in seen_source_dois for doi in citation_dois):
        raise ValueError("Edited document citation references an unknown source DOI")

    style = content.get("style", {})
    if not isinstance(style, dict):
        raise ValueError("Edited document style must be an object")
    if "bold" in style and not isinstance(style["bold"], bool):
        raise ValueError("Edited document bold style is invalid")
    if "italic" in style and not isinstance(style["italic"], bool):
        raise ValueError("Edited document italic style is invalid")
    if "fontSize" in style and (not isinstance(style["fontSize"], int) or not 9 <= style["fontSize"] <= 18):
        raise ValueError("Edited document font size is invalid")
    return content


def process_project_message(raw_payload: str) -> tuple[str, str, str]:
    """Validate a queued request and report honest readiness state."""
    payload = json.loads(raw_payload)
    job_id = payload["id"]
    if not payload.get("description") or not payload.get("formats"):
        raise ValueError("Project description and output formats are required")
    if not isinstance(payload.get("description"), str) or len(payload["description"]) > 12_000:
        raise ValueError("Project description exceeds the supported 12000-character limit")
    edited_content = payload.get("editedContent")
    if edited_content is not None:
        _validate_edited_content(edited_content)
        return job_id, "ready_to_generate", "Edited document content validated. Rebuilding requested files."
    settings = AISettings.from_env()
    if not settings.configured:
        return job_id, "awaiting_provider", "Request validated. AI generation provider is not configured yet."
    return job_id, "ready_to_generate", "Request validated. Starting AI content generation."


async def process_and_generate(raw_payload: str) -> None:
    payload = json.loads(raw_payload)
    job_id, status, message = process_project_message(raw_payload)
    if status == "awaiting_provider":
        await asyncio.to_thread(_set_job_state, job_id, status, message)
        return

    edited_content = payload.get("editedContent")
    research_requested = bool(re.search(
        r"\b(research|literature review|references|citations|evidence|studies|научн\w*|исслед\w*|источник\w*|литературн\w*)\b",
        str(payload.get("description", "")),
        flags=re.IGNORECASE,
    )) and not isinstance(edited_content, dict)
    await asyncio.to_thread(
        _set_job_state,
        job_id,
        "researching_sources" if research_requested else "generating_content",
        "Searching Crossref for DOI-backed scholarly metadata." if research_requested else (
            "Preparing document files from your edits." if isinstance(edited_content, dict) else "AI is preparing structured document content."
        ),
    )
    if isinstance(edited_content, dict):
        content = edited_content
    else:
        sources = []
        if research_requested:
            try:
                sources = await search_crossref(
                    f"{payload.get('name', 'NEXORA project')} {payload.get('description', '')}",
                    limit=6,
                )
            except Exception:
                sources = []
        await asyncio.to_thread(
            _set_job_state,
            job_id,
            "generating_content",
            "Crossref metadata retrieved. AI is drafting with source references." if sources else (
                "No DOI-backed Crossref records were available. AI will not invent citations."
                if research_requested else "AI is preparing structured document content."
            ),
        )
        gateway = AIGateway()
        source_version_id = payload.get("sourceVersionId")
        source_content = None
        source_preview = None
        if source_version_id:
            source_key = f"nexora:job:{source_version_id}"
            source_content, source_preview = await asyncio.gather(
                asyncio.to_thread(redis_client.hget, source_key, "sourceContent"),
                asyncio.to_thread(redis_client.hget, source_key, "preview"),
            )
        revision_context = _build_revision_context(source_content, source_preview)
        prompt = (
            f"Project name: {payload.get('name', 'NEXORA project')}\n"
            f"Requested output formats: {', '.join(payload['formats'])}\n"
            f"{revision_context}\n"
            f"User brief and requested changes:\n{payload['description']}\n"
            + (
                "Crossref metadata records retrieved for this research task (metadata is real; peer-review status and claim accuracy are not guaranteed):\n"
                + json.dumps(sources, ensure_ascii=False)
                + "\nUse only these records for numbered citations such as [1]. Never invent a DOI, author, title, quotation, statistic or source. "
                "If these records do not support a claim, qualify it and do not cite it.\n"
                if sources else (
                    "No DOI-backed Crossref sources were available. Do not invent references or citations.\n"
                    if research_requested else ""
                )
            )
            + "When revising an existing version, preserve correct and useful material, apply the requested changes, "
            "and do not claim changes that are not reflected in the generated content."
        )
        max_prompt_chars = _max_prompt_chars()
        prompt_chars = len(SYSTEM_PROMPT) + len(prompt)
        if prompt_chars > max_prompt_chars:
            raise ValueError("Prepared AI prompt exceeds the configured character limit")
        try:
            content = await gateway.generate_json(system=SYSTEM_PROMPT, prompt=prompt)
        finally:
            # Persist provider-reported usage even when a bounded response is truncated
            # or malformed; failed attempts can still consume billable tokens.
            with suppress(Exception):
                await asyncio.to_thread(_persist_provider_usage, job_id, getattr(gateway, "last_usage", None))
        if sources:
            content = attach_research_sources(content, sources, payload["formats"])

    # Provider output is untrusted input too: enforce the same bounded Office schema
    # used for user-edited rebuilds before previews, rendering, or persistence.
    content = _validate_edited_content(content)
    preview = _build_preview(content)
    content_json = json.dumps(content, ensure_ascii=False)
    metadata = {"preview": json.dumps(preview, ensure_ascii=False)}
    if len(content_json) <= 250000:
        metadata["sourceContent"] = content_json
    await asyncio.to_thread(
        redis_client.hset, f"nexora:job:{job_id}",
        mapping=metadata,
    )
    await asyncio.to_thread(_set_job_state, job_id, "creating_files", "Creating editable office files.")
    with tempfile.TemporaryDirectory(prefix=f"nexora-{job_id}-") as temp:
        output_dir = Path(temp)
        paths = await asyncio.to_thread(
            generate_artifacts,
            content=content,
            formats=payload["formats"],
            project_name=payload.get("name", "NEXORA project"),
            output_dir=output_dir,
        )
        if not paths:
            raise RuntimeError("No output files were generated")
        artifacts = await asyncio.to_thread(upload_artifacts, job_id, paths)
        manifest_entries = []
        for path, artifact in zip(paths, artifacts):
            digest = hashlib.sha256()
            with path.open("rb") as stream:
                for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                    digest.update(chunk)
            manifest_entries.append({
                "name": artifact["name"],
                "key": artifact["key"],
                "sizeBytes": path.stat().st_size,
                "sha256": digest.hexdigest(),
                "contentType": mimetypes.guess_type(path.name)[0] or "application/octet-stream",
            })
        manifest = {
            "schemaVersion": 1,
            "jobId": job_id,
            "algorithm": "sha256",
            "artifacts": manifest_entries,
        }

    try:
        await asyncio.to_thread(
            redis_client.hset, f"nexora:job:{job_id}",
            mapping={
                "artifacts": json.dumps(artifacts, ensure_ascii=False),
                "artifactManifest": json.dumps(manifest, ensure_ascii=False),
            },
        )
        root_project_id = payload.get("rootProjectId") or job_id
        version_number = int(payload.get("versionNumber") or 1)
        await asyncio.to_thread(_mark_current_version, root_project_id, job_id, version_number)
    except Exception:
        # Do not leave downloadable objects behind when durable job/version
        # metadata could not be committed.
        with suppress(Exception):
            await asyncio.to_thread(delete_artifacts, artifacts)
        with suppress(Exception):
            await asyncio.to_thread(redis_client.hdel, f"nexora:job:{job_id}", "artifacts", "artifactManifest")
        raise
    await asyncio.to_thread(_set_job_state, job_id, "completed", "Documents generated and stored. Download links are issued on demand and expire after five minutes.")



def _classify_generation_error(exc: Exception) -> tuple[bool, str, str]:
    """Return retryability, a safe public error code, and a user-facing message."""
    from app.ai_gateway import ProviderOutputLimitError

    if isinstance(exc, ProviderOutputLimitError):
        return False, "provider_output_limit_reached", "The AI response reached the configured output limit. Increase the worker output-token setting or shorten the request, then retry."
    if isinstance(exc, ClientError):
        response = exc.response or {}
        status = response.get("ResponseMetadata", {}).get("HTTPStatusCode", 0)
        code = response.get("Error", {}).get("Code", "")
        if status >= 500 or code in ("SlowDown", "Throttling", "RequestTimeout", "InternalError", "ServiceUnavailable"):
            return True, "storage_temporarily_unavailable", "File storage is temporarily unavailable. The task will retry automatically."
        return False, "storage_request_rejected", "File storage rejected the operation. Please contact support if it persists."
    if isinstance(exc, (httpx.TimeoutException, httpx.TransportError, redis.RedisError, BotoCoreError, OSError)):
        if isinstance(exc, BotoCoreError):
            return True, "storage_temporarily_unavailable", "File storage is temporarily unavailable. The task will retry automatically."
        if isinstance(exc, redis.RedisError):
            return True, "queue_temporarily_unavailable", "Temporary queue storage issue. The task will retry automatically."
        return True, "provider_or_network_unavailable", "A temporary network or provider issue occurred. The task will retry automatically."
    if isinstance(exc, httpx.HTTPStatusError):
        code = exc.response.status_code
        if code in (408, 425, 429) or code >= 500:
            return True, "provider_temporarily_unavailable", "The AI provider is temporarily unavailable or rate-limiting requests. The task will retry automatically."
        return False, "provider_request_rejected", "The AI provider rejected the request. Check the task settings and try again."
    return False, "generation_failed", "Generation could not be completed. Review the request and try again."


def _requeue_for_retry(
    raw_payload: str,
    next_payload: str,
    job_id: str,
    attempt: int,
    error_code: str,
    message: str,
) -> bool:
    """Atomically acknowledge the current delivery and enqueue its next attempt."""
    script = """
    local removed = redis.call('LREM', KEYS[1], 1, ARGV[1])
    if removed > 0 then
        redis.call('LPUSH', KEYS[2], ARGV[2])
        redis.call('HSET', KEYS[3], 'status', 'retrying', 'message', ARGV[4],
            'errorCode', ARGV[5], 'attempt', ARGV[3])
        local event = cjson.encode({
            status = 'retrying', message = ARGV[4], errorCode = ARGV[5],
            attempt = tonumber(ARGV[3]), createdAt = ARGV[6]
        })
        redis.call('LPUSH', KEYS[4], event)
        redis.call('LTRIM', KEYS[4], 0, 49)
        redis.call('HINCRBY', KEYS[5], 'jobs_retried', 1)
        redis.call('HINCRBY', KEYS[5], 'retry:' .. ARGV[5], 1)
        return 1
    end
    return 0
    """
    return bool(redis_client.eval(
        script, 5, PROCESSING_QUEUE_KEY, QUEUE_KEY,
        f"nexora:job:{job_id}", f"nexora:job:{job_id}:history", METRICS_KEY,
        raw_payload, next_payload, str(attempt), message, error_code,
        datetime.now(timezone.utc).isoformat(),
    ))


def _cleanup_failed_job_artifacts(job_id: str) -> None:
    """Remove partial objects for a terminally failed job, if metadata was committed."""
    key = f"nexora:job:{job_id}"
    raw = redis_client.hget(key, "artifacts")
    if raw:
        artifacts = json.loads(raw)
        if isinstance(artifacts, list):
            delete_artifacts(artifacts)
    redis_client.hdel(key, "artifacts", "artifactManifest")


def recover_processing_jobs() -> int:
    """Move jobs left in the processing list back to the durable pending queue.

    The current deployment runs one worker consumer. A multi-replica deployment
    must replace this startup recovery with Redis Streams consumer groups.
    """
    recovered = 0
    while redis_client.rpoplpush(PROCESSING_QUEUE_KEY, QUEUE_KEY):
        recovered += 1
    return recovered


async def queue_worker() -> None:
    while True:
        try:
            raw_payload = await asyncio.to_thread(
                redis_client.brpoplpush, QUEUE_KEY, PROCESSING_QUEUE_KEY, 5
            )
            if not raw_payload:
                continue
            handled = False
            already_acknowledged = False
            job_id = None
            try:
                payload = json.loads(raw_payload)
                job_id = payload.get("id")
                job_status = None
                if job_id:
                    job_status = await asyncio.to_thread(
                        redis_client.hget, f"nexora:job:{job_id}", "status"
                    )
                if job_status in ("completed", "awaiting_provider"):
                    handled = True
                elif job_status == "failed":
                    await asyncio.to_thread(_cleanup_failed_job_artifacts, job_id)
                    handled = True
                else:
                    await process_and_generate(raw_payload)
                    handled = True
                    with suppress(Exception):
                        if await asyncio.to_thread(redis_client.hget, f"nexora:job:{job_id}", "status") == "completed":
                            await asyncio.to_thread(redis_client.hincrby, METRICS_KEY, "jobs_completed", 1)
            except asyncio.CancelledError:
                raise
            except Exception as exc:
                frames = traceback.extract_tb(exc.__traceback__)
                trace = " -> ".join(f"{Path(frame.filename).name}:{frame.lineno}:{frame.name}" for frame in frames[-6:])
                logger.error("Generation job failed: job_id=%s exception_type=%s trace=%s", job_id or "unknown", type(exc).__name__, trace)
                try:
                    if job_id is None:
                        payload = json.loads(raw_payload)
                        job_id = payload.get("id")
                    if not job_id:
                        handled = False
                    else:
                        retryable, error_code, public_message = _classify_generation_error(exc)
                        attempt = payload.get("attempt", 0)
                        if isinstance(attempt, bool) or not isinstance(attempt, int) or attempt < 0:
                            attempt = 0
                        if retryable and attempt < MAX_JOB_ATTEMPTS - 1:
                            next_attempt = attempt + 1
                            next_payload = dict(payload)
                            next_payload["attempt"] = next_attempt
                            retry_payload = json.dumps(next_payload, ensure_ascii=False)
                            handled = await asyncio.to_thread(
                                _requeue_for_retry,
                                raw_payload, retry_payload, job_id, next_attempt,
                                error_code, public_message,
                            )
                            if handled:
                                already_acknowledged = True
                                await asyncio.sleep(min(2 ** next_attempt, 8))
                        else:
                            await asyncio.to_thread(
                                _set_job_state, job_id, "failed", public_message,
                                error_code=error_code, attempt=attempt + 1,
                            )
                            with suppress(Exception):
                                await asyncio.to_thread(redis_client.hincrby, METRICS_KEY, "jobs_failed", 1)
                                await asyncio.to_thread(redis_client.hincrby, METRICS_KEY, f"failed:{error_code}", 1)
                            await asyncio.to_thread(_cleanup_failed_job_artifacts, job_id)
                            handled = True
                except Exception:
                    # If status persistence or cleanup fails, retain the processing
                    # delivery so startup recovery can safely redeliver it.
                    handled = False
            if handled and not already_acknowledged:
                await asyncio.to_thread(redis_client.lrem, PROCESSING_QUEUE_KEY, 1, raw_payload)
        except asyncio.CancelledError:
            raise
        except Exception:
            await asyncio.sleep(2)


@asynccontextmanager
async def lifespan(_: FastAPI):
    await asyncio.to_thread(recover_processing_jobs)
    task = asyncio.create_task(queue_worker())
    try:
        yield
    finally:
        task.cancel()
        with suppress(asyncio.CancelledError):
            await task


app = FastAPI(title="NEXORA Workers", version="0.3.0", lifespan=lifespan)



class SignArtifactRequest(BaseModel):
    key: str
    expected_size_bytes: int
    expected_sha256: str


@app.post("/internal/artifacts/sign")
def sign_artifact(
    request: SignArtifactRequest,
    x_internal_token: str | None = Header(default=None),
):
    expected = os.getenv("INTERNAL_API_TOKEN", "")
    if not expected or not hmac.compare_digest(x_internal_token or "", expected):
        raise HTTPException(status_code=401, detail="unauthorized")
    try:
        validate_artifact_key(request.key)
        verify_artifact_integrity(request.key, request.expected_size_bytes, request.expected_sha256)
    except ValueError:
        raise HTTPException(status_code=400, detail="invalid_artifact_manifest")
    except Exception:
        raise HTTPException(status_code=409, detail="artifact_integrity_check_failed")
    try:
        return {"downloadUrl": create_download_url(request.key, expires_in=300)}
    except Exception:
        raise HTTPException(status_code=503, detail="artifact_signing_unavailable")



class ResearchSearchRequest(BaseModel):
    query: str
    limit: int = 8


class StreamArtifactRequest(BaseModel):
    key: str
    expected_size_bytes: int
    expected_sha256: str


@app.post("/internal/artifacts/stream")
def stream_artifact(
    request: StreamArtifactRequest,
    x_internal_token: str | None = Header(default=None),
):
    expected = os.getenv("INTERNAL_API_TOKEN", "")
    if not expected or not hmac.compare_digest(x_internal_token or "", expected):
        raise HTTPException(status_code=401, detail="unauthorized")
    try:
        staged, content_type = prepare_verified_artifact_download(
            request.key, request.expected_size_bytes, request.expected_sha256
        )
    except ValueError:
        raise HTTPException(status_code=400, detail="invalid_artifact_manifest")
    except Exception:
        raise HTTPException(status_code=409, detail="artifact_integrity_check_failed")

    filename = quote(Path(request.key).name)
    def chunks():
        try:
            while True:
                chunk = staged.read(1024 * 1024)
                if not chunk:
                    break
                yield chunk
        finally:
            staged.close()

    return StreamingResponse(
        chunks(),
        media_type=content_type,
        headers={
            "Content-Length": str(request.expected_size_bytes),
            "Content-Disposition": f"attachment; filename*=UTF-8''{filename}",
            "Cache-Control": "no-store",
            "X-Content-Type-Options": "nosniff",
        },
    )


@app.post("/internal/research/search")
async def internal_research_search(
    request: ResearchSearchRequest,
    x_internal_token: str | None = Header(default=None),
):
    expected = os.getenv("INTERNAL_API_TOKEN", "")
    if not expected or not hmac.compare_digest(x_internal_token or "", expected):
        raise HTTPException(status_code=401, detail="unauthorized")
    query = " ".join(request.query.split())[:300]
    if len(query) < 3:
        raise HTTPException(status_code=400, detail="query_too_short")
    if not 1 <= request.limit <= 8:
        raise HTTPException(status_code=400, detail="invalid_limit")
    try:
        sources = await search_crossref(query, limit=request.limit)
        return {"sources": sources, "provider": "Crossref", "metadataOnly": True}
    except Exception:
        raise HTTPException(status_code=502, detail="research_provider_unavailable")


@app.get("/internal/metrics")
def internal_metrics(
    x_internal_token: str | None = Header(default=None),
):
    expected = os.getenv("INTERNAL_API_TOKEN", "")
    if not expected or not hmac.compare_digest(x_internal_token or "", expected):
        raise HTTPException(status_code=401, detail="unauthorized")
    try:
        counters = redis_client.hgetall(METRICS_KEY)
        return {
            "queue": {
                "pending": redis_client.llen(QUEUE_KEY),
                "processing": redis_client.llen(PROCESSING_QUEUE_KEY),
            },
            "generation": {key: int(value) for key, value in counters.items()},
            "maxAttempts": MAX_JOB_ATTEMPTS,
        }
    except (redis.RedisError, TypeError, ValueError):
        raise HTTPException(status_code=503, detail="metrics_unavailable")


@app.get("/health")
def health():
    try:
        redis_client.ping()
        queue_status = "ok"
    except redis.RedisError:
        queue_status = "unavailable"
    return {
        "status": "ok",
        "service": "nexora-workers",
        "queue": queue_status,
        "ai": provider_status(),
    }
