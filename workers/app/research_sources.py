"""Verified scholarly metadata lookup using the Crossref public REST API."""
from __future__ import annotations

import os
import re
from typing import Any

import httpx


CROSSREF_URL = "https://api.crossref.org/works"
USER_AGENT = "NEXORA-AI/1.0 (scholarly metadata lookup)"


def _year(item: dict[str, Any]) -> str:
    for key in ("published-print", "published-online", "published", "created"):
        date = item.get(key, {})
        parts = date.get("date-parts", []) if isinstance(date, dict) else []
        if parts and isinstance(parts[0], list) and parts[0]:
            return str(parts[0][0])
    return ""


def _authors(item: dict[str, Any]) -> list[str]:
    result = []
    raw_authors = item.get("author", [])\n    for author in (raw_authors[:8] if isinstance(raw_authors, list) else []):
        if not isinstance(author, dict):
            continue
        name = " ".join(
            part for part in (str(author.get("given", "")).strip(), str(author.get("family", "")).strip())
            if part
        )
        if name:
            result.append(name[:100])
    return result


def _normalise_item(item: object) -> dict[str, Any] | None:
    if not isinstance(item, dict):
        return None
    doi = str(item.get("DOI") or "").strip().lower()
    if not re.fullmatch(r"10\.\d{4,9}/[^\s]+", doi):
        return None
    title_value = item.get("title", [])
    title = str(title_value[0]).strip() if isinstance(title_value, list) and title_value else ""
    if not title:
        return None
    container = item.get("container-title", [])
    journal = str(container[0]).strip() if isinstance(container, list) and container else ""
    return {
        "title": title[:400],
        "authors": _authors(item),
        "year": _year(item),
        "containerTitle": journal[:240],
        "publisher": str(item.get("publisher") or "")[:200],
        "type": str(item.get("type") or "")[:80],
        "doi": doi,
        "url": f"https://doi.org/{doi}",
        "metadataVerified": True,
        "verificationProvider": "Crossref",
    }


async def search_crossref(
    query: str,
    *,
    limit: int = 6,
    transport: httpx.AsyncBaseTransport | None = None,
) -> list[dict[str, Any]]:
    """Return DOI-backed records whose metadata was returned by Crossref.

    This verifies the bibliographic metadata record, not peer-review status or
    the truth of claims made by a publication.
    """
    cleaned = " ".join(str(query).split())[:300]
    if len(cleaned) < 3:
        return []
    params = {"query.bibliographic": cleaned, "rows": str(max(1, min(limit, 8)))}
    mailto = os.getenv("CROSSREF_MAILTO", "").strip()
    if mailto:
        params["mailto"] = mailto
    headers = {"User-Agent": USER_AGENT, "Accept": "application/json"}
    async with httpx.AsyncClient(
        timeout=httpx.Timeout(12.0, connect=5.0),
        transport=transport,
        follow_redirects=True,
    ) as client:
        response = await client.get(CROSSREF_URL, params=params, headers=headers)
        response.raise_for_status()
    payload = response.json()
    items = payload.get("message", {}).get("items", []) if isinstance(payload, dict) else []
    results = []
    seen = set()
    for item in items if isinstance(items, list) else []:
        source = _normalise_item(item)
        if source and source["doi"] not in seen:
            seen.add(source["doi"])
            results.append(source)
        if len(results) >= max(1, min(limit, 8)):
            break
    return results


def attach_research_sources(content: dict[str, Any], sources: list[dict[str, Any]], formats: list[str]) -> dict[str, Any]:
    """Append source records as editable references to requested Office formats."""
    if not sources:
        return content
    content["sources"] = sources
    citations = []
    for index, source in enumerate(sources, start=1):
        authors = ", ".join(source.get("authors", [])) or "Author not listed"
        year = source.get("year") or "n.d."
        venue = source.get("containerTitle") or source.get("publisher") or "Publication metadata"
        citations.append(
            f"[{index}] {authors} ({year}). {source['title']}. {venue}. {source['url']}"
        )
    if "DOCX" in formats:
        sections = content.setdefault("sections", [])
        if isinstance(sections, list):
            sections.append({"heading": "Verified references", "body": citations})
    if "PPTX" in formats:
        slides = content.setdefault("slides", [])
        if isinstance(slides, list):
            for start in range(0, len(citations), 5):
                slides.append({
                    "title": "References" if start == 0 else "References (continued)",
                    "bullets": citations[start:start + 5],
                    "notes": "Bibliographic metadata retrieved from Crossref. Metadata verification does not imply peer-review verification.",
                })
    if "XLSX" in formats:
        sheets = content.setdefault("sheets", [])
        if isinstance(sheets, list):
            rows = [["Title", "Authors", "Year", "Journal / Publisher", "DOI", "Metadata source"]]
            rows.extend([
                [
                    source["title"],
                    ", ".join(source.get("authors", [])),
                    source.get("year", ""),
                    source.get("containerTitle") or source.get("publisher", ""),
                    source["doi"],
                    "Crossref",
                ]
                for source in sources
            ])
            sheets.append({"name": "Sources", "rows": rows})
    return content
