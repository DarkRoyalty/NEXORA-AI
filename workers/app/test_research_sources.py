import asyncio
import json

import httpx

from app.research_sources import _normalise_item, attach_research_sources, search_crossref


def test_crossref_normalises_only_doi_backed_metadata():
    source = _normalise_item({
        "DOI": "10.1234/Example.DOI",
        "title": ["A verified research title"],
        "author": [{"given": "Ada", "family": "Lovelace"}],
        "published": {"date-parts": [[2024, 3, 1]]},
        "container-title": ["Journal of Tests"],
        "publisher": "Example Publisher",
        "type": "journal-article",
    })
    assert source is not None
    assert source["doi"] == "10.1234/example.doi"
    assert source["url"] == "https://doi.org/10.1234/example.doi"
    assert source["authors"] == ["Ada Lovelace"]
    assert source["year"] == "2024"
    assert source["metadataVerified"] is True
    assert source["verificationProvider"] == "Crossref"
    assert _normalise_item({"DOI": "not-a-doi", "title": ["No"]}) is None
    assert _normalise_item({"DOI": "10.1234/no-title", "title": []}) is None


def test_crossref_search_uses_public_metadata_and_deduplicates_dois():
    seen = {}

    def handler(request: httpx.Request) -> httpx.Response:
        seen["url"] = str(request.url)
        seen["agent"] = request.headers.get("User-Agent")
        return httpx.Response(200, json={
            "message": {
                "items": [
                    {"DOI": "10.5555/alpha", "title": ["Alpha"]},
                    {"DOI": "10.5555/alpha", "title": ["Alpha duplicate"]},
                    {"DOI": "invalid", "title": ["Not a DOI"]},
                    {"DOI": "10.5555/beta", "title": ["Beta"]},
                ]
            }
        })

    result = asyncio.run(search_crossref(
        "  climate   adaptation  ",
        limit=6,
        transport=httpx.MockTransport(handler),
    ))
    assert [item["doi"] for item in result] == ["10.5555/alpha", "10.5555/beta"]
    assert "query.bibliographic=climate" in seen["url"]
    assert "adaptation" in seen["url"]
    assert seen["agent"].startswith("NEXORA-AI/")


def test_crossref_search_rejects_too_short_query_without_network():
    result = asyncio.run(search_crossref("  "))
    assert result == []


def test_research_sources_are_added_as_editable_office_content():
    source = {
        "title": "A verified research title",
        "authors": ["Ada Lovelace"],
        "year": "2024",
        "containerTitle": "Journal of Tests",
        "publisher": "Example Publisher",
        "doi": "10.1234/example",
        "url": "https://doi.org/10.1234/example",
        "metadataVerified": True,
        "verificationProvider": "Crossref",
    }
    content = {"title": "Research report", "summary": "Summary", "sections": [], "slides": [], "sheets": []}
    result = attach_research_sources(content, [source], ["DOCX", "PPTX", "XLSX"])
    assert result["sources"][0]["metadataVerified"] is True
    assert result["sections"][0]["heading"] == "Verified references"
    assert "[1] Ada Lovelace (2024)." in result["sections"][0]["body"][0]
    assert result["slides"][0]["title"] == "References"
    assert result["sheets"][0]["name"] == "Sources"
    assert result["sheets"][0]["rows"][1][4] == "10.1234/example"
