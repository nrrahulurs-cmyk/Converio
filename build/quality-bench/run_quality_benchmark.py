#!/usr/bin/env python3
"""
Converio Principal Document Conversion Quality Benchmark & Regression Evaluator.

Generates a deterministic real-world + ground-truth benchmark corpus (DOCX, XLSX,
PPTX, native complex PDF with ruled + booktabs tables, skewed/noisy scanned PDF,
90-deg rotated scanned PDF, and high-res graphics PDF), runs Converio's actual CLI
pipelines, and computes measurable quality metrics:
  - Visual SSIM (Wang et al. 2004 Gaussian-window SSIM) & PSNR (dB)
  - Normalized Text Accuracy & Unicode / Math Symbol Preservation
  - Exact OCR Character Error Rate (CER) & Word Error Rate (WER)
  - Table Detection, Row/Column Structure & Cell Text Accuracy
  - Editability Audit (verifying genuine OpenXML text/tables vs full-page raster)
  - Hyperlink, Bookmark, Font & Page-Count Consistency
  - File Size & Execution Latency
"""

from __future__ import annotations

import argparse
import io
import json
import math
import os
import re
import shutil
import subprocess
import sys
import time
import zipfile
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Any

import cv2
import fitz  # PyMuPDF
import numpy as np
from lxml import etree
from PIL import Image, ImageDraw, ImageFont
from pptx import Presentation
from pptx.dml.color import RGBColor
from pptx.util import Inches, Pt
from scipy.ndimage import gaussian_filter

ROOT = Path(__file__).resolve().parent.parent.parent
SOFFICE = "/opt/homebrew/bin/soffice"
REAL_DEMO_PDF = ROOT / "docs" / "Converio-Project-Demonstration-Guide.pdf"

W_NS = "{http://schemas.openxmlformats.org/wordprocessingml/2006/main}"
R_NS = "{http://schemas.openxmlformats.org/officeDocument/2006/relationships}"
A_NS = "{http://schemas.openxmlformats.org/drawingml/2006/main}"
P_NS = "{http://schemas.openxmlformats.org/presentationml/2006/main}"
S_NS = "{http://schemas.openxmlformats.org/spreadsheetml/2006/main}"


# ───────────────────────── Metric Algorithms ─────────────────────────

def compute_ssim(img1: np.ndarray, img2: np.ndarray) -> float:
    """Compute Wang et al. (2004) luminance SSIM on two RGB/BGR uint8 images."""
    if img1.shape != img2.shape:
        img2 = cv2.resize(img2, (img1.shape[1], img1.shape[0]), interpolation=cv2.INTER_AREA)
    g1 = cv2.cvtColor(img1, cv2.COLOR_RGB2GRAY).astype(np.float64) if img1.ndim == 3 else img1.astype(np.float64)
    g2 = cv2.cvtColor(img2, cv2.COLOR_RGB2GRAY).astype(np.float64) if img2.ndim == 3 else img2.astype(np.float64)
    c1 = (0.01 * 255.0) ** 2
    c2 = (0.03 * 255.0) ** 2
    mu1 = gaussian_filter(g1, sigma=1.5)
    mu2 = gaussian_filter(g2, sigma=1.5)
    sigma1_sq = gaussian_filter(g1 * g1, sigma=1.5) - mu1 * mu1
    sigma2_sq = gaussian_filter(g2 * g2, sigma=1.5) - mu2 * mu2
    sigma12 = gaussian_filter(g1 * g2, sigma=1.5) - mu1 * mu2
    num = (2.0 * mu1 * mu2 + c1) * (2.0 * sigma12 + c2)
    den = (mu1 * mu1 + mu2 * mu2 + c1) * (sigma1_sq + sigma2_sq + c2)
    return float(np.mean(num / np.maximum(den, 1e-12)))


def compute_psnr(img1: np.ndarray, img2: np.ndarray) -> float:
    if img1.shape != img2.shape:
        img2 = cv2.resize(img2, (img1.shape[1], img1.shape[0]), interpolation=cv2.INTER_AREA)
    mse = float(np.mean((img1.astype(np.float64) - img2.astype(np.float64)) ** 2))
    if mse < 1e-10:
        return 99.9
    return float(10.0 * math.log10((255.0 ** 2) / mse))


def levenshtein(a: list[Any] | str, b: list[Any] | str) -> int:
    if len(a) < len(b):
        a, b = b, a
    if not b:
        return len(a)
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        curr = [i]
        for j, cb in enumerate(b, 1):
            cost = 0 if ca == cb else 1
            curr.append(min(curr[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost))
        prev = curr
    return prev[-1]


def normalize_ws(text: str) -> str:
    return re.sub(r"\s+", " ", text or "").strip()


def compute_cer_wer(reference: str, hypothesis: str) -> tuple[float, float]:
    ref_n = normalize_ws(reference)
    hyp_n = normalize_ws(hypothesis)
    cer = levenshtein(ref_n, hyp_n) / max(1, len(ref_n))
    ref_w = ref_n.split()
    hyp_w = hyp_n.split()
    wer = levenshtein(ref_w, hyp_w) / max(1, len(ref_w))
    return round(cer * 100.0, 2), round(wer * 100.0, 2)


def render_pdf_pages(pdf_path: Path, dpi: int = 120) -> list[np.ndarray]:
    doc = fitz.open(str(pdf_path))
    imgs = []
    zoom = dpi / 72.0
    mat = fitz.Matrix(zoom, zoom)
    for page in doc:
        pix = page.get_pixmap(matrix=mat, alpha=False)
        arr = np.frombuffer(pix.samples, dtype=np.uint8).reshape(pix.height, pix.width, 3)
        imgs.append(arr.copy())
    doc.close()
    return imgs


def render_office_to_pdf(office_path: Path, out_dir: Path) -> Path:
    out_dir.mkdir(parents=True, exist_ok=True)
    profile = out_dir.parent / "lo-eval-profile"
    pdf = out_dir / (office_path.stem + ".pdf")
    for attempt in range(2):
        res = subprocess.run(
            [SOFFICE, f"-env:UserInstallation=file://{profile}", "--headless", "--norestore", "--nolockcheck", "--convert-to", "pdf", "--outdir", str(out_dir), str(office_path)],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            timeout=90,
        )
        if pdf.is_file() and pdf.stat().st_size > 0:
            return pdf
        if attempt == 0:
            time.sleep(1.0)
    raise FileNotFoundError(f"LibreOffice did not render {office_path}: {res.stderr.strip()}")


def pdf_visual_similarity(pdf_a: Path, pdf_b: Path, dpi: int = 120) -> tuple[float, float, int, int]:
    imgs_a = render_pdf_pages(pdf_a, dpi=dpi)
    imgs_b = render_pdf_pages(pdf_b, dpi=dpi)
    n = min(len(imgs_a), len(imgs_b))
    if n == 0:
        return 0.0, 0.0, len(imgs_a), len(imgs_b)
    ssims = [compute_ssim(imgs_a[i], imgs_b[i]) for i in range(n)]
    psnrs = [compute_psnr(imgs_a[i], imgs_b[i]) for i in range(n)]
    return round(float(np.mean(ssims)), 4), round(float(np.mean(psnrs)), 2), len(imgs_a), len(imgs_b)


def extract_pdf_text_and_meta(pdf_path: Path) -> dict[str, Any]:
    doc = fitz.open(str(pdf_path))
    pages_text = [p.get_text("text") for p in doc]
    links = []
    fonts = set()
    for p in doc:
        for l in p.get_links():
            if l.get("uri"):
                links.append(l["uri"])
        for f in p.get_fonts():
            if f[3]:
                fonts.add(f[3])
    toc = doc.get_toc()
    count = len(doc)
    doc.close()
    return {
        "pages": count,
        "text": "\n".join(pages_text),
        "links": links,
        "fonts": sorted(fonts),
        "bookmarks": len(toc),
    }


def inspect_docx(docx_path: Path) -> dict[str, Any]:
    with zipfile.ZipFile(docx_path, "r") as z:
        doc_xml = etree.fromstring(z.read("word/document.xml"))
        rels_xml = etree.fromstring(z.read("word/_rels/document.xml.rels")) if "word/_rels/document.xml.rels" in z.namelist() else None
        headers = [n for n in z.namelist() if re.match(r"word/header\d+\.xml$", n)]
        footers = [n for n in z.namelist() if re.match(r"word/footer\d+\.xml$", n)]
        media = [n for n in z.namelist() if n.startswith("word/media/")]

    paragraphs = doc_xml.findall(f".//{W_NS}body/{W_NS}p")
    all_texts = [t.text for t in doc_xml.findall(f".//{W_NS}t") if t.text]
    tables = doc_xml.findall(f".//{W_NS}tbl")
    table_details = []
    for tbl in tables:
        rows = tbl.findall(f"./{W_NS}tr")
        grid = []
        merges = 0
        for tr in rows:
            row_cells = []
            for tc in tr.findall(f"./{W_NS}tc"):
                cell_txt = normalize_ws(" ".join(t.text or "" for t in tc.findall(f".//{W_NS}t")))
                row_cells.append(cell_txt)
                if tc.find(f".//{W_NS}gridSpan") is not None or tc.find(f".//{W_NS}vMerge") is not None:
                    merges += 1
            grid.append(row_cells)
        table_details.append({"rows": len(rows), "cols": max((len(r) for r in grid), default=0), "merges": merges, "grid": grid})

    fonts = set()
    for rf in doc_xml.findall(f".//{W_NS}rFonts"):
        for attr in ("ascii", "hAnsi", "cs"):
            v = rf.get(f"{W_NS}{attr}")
            if v:
                fonts.add(v)

    links = []
    if rels_xml is not None:
        for rel in rels_xml:
            if "hyperlink" in (rel.get("Type") or "").lower():
                links.append(rel.get("Target"))

    drawings = doc_xml.findall(f".//{W_NS}drawing")
    full_text = normalize_ws(" ".join(all_texts))
    editable = len(full_text) >= 40 and len(paragraphs) >= 1
    return {
        "valid_ooxml": True,
        "editable": editable,
        "paragraphs": len(paragraphs),
        "char_count": len(full_text),
        "text": full_text,
        "tables": len(tables),
        "table_details": table_details,
        "fonts": sorted(fonts),
        "links": links,
        "headers": len(headers),
        "footers": len(footers),
        "drawings": len(drawings),
        "media_files": len(media),
    }


def inspect_xlsx(xlsx_path: Path) -> dict[str, Any]:
    with zipfile.ZipFile(xlsx_path, "r") as z:
        names = z.namelist()
        shared: list[str] = []
        if "xl/sharedStrings.xml" in names:
            ss = etree.fromstring(z.read("xl/sharedStrings.xml"))
            for si in ss.findall(f"{S_NS}si"):
                shared.append("".join(t.text or "" for t in si.findall(f".//{S_NS}t")))
        sheets = sorted([n for n in names if re.match(r"xl/worksheets/sheet\d+\.xml$", n)])
        sheet_summaries = []
        total_cells = 0
        numeric_cells = 0
        merged_ranges = 0
        all_values: list[str] = []
        for sname in sheets:
            sx = etree.fromstring(z.read(sname))
            rows = sx.findall(f".//{S_NS}sheetData/{S_NS}row")
            m_cells = sx.findall(f".//{S_NS}mergeCells/{S_NS}mergeCell")
            merged_ranges += len(m_cells)
            grid = []
            for r in rows:
                row_vals = []
                for c in r.findall(f"{S_NS}c"):
                    t = c.get("t")
                    v_el = c.find(f"{S_NS}v")
                    is_el = c.find(f"{S_NS}is")
                    val = ""
                    if t == "s" and v_el is not None and v_el.text is not None:
                        val = shared[int(v_el.text)]
                    elif t == "inlineStr" and is_el is not None:
                        val = "".join(x.text or "" for x in is_el.findall(f".//{S_NS}t"))
                    elif v_el is not None and v_el.text is not None:
                        val = v_el.text
                        if t in (None, "n"):
                            numeric_cells += 1
                    if val:
                        total_cells += 1
                        all_values.append(val)
                    row_vals.append(val)
                grid.append(row_vals)
            sheet_summaries.append({"rows": len(rows), "cols": max((len(r) for r in grid), default=0), "merges": len(m_cells), "grid": grid})
    return {
        "valid_ooxml": True,
        "editable": total_cells > 0,
        "sheets": len(sheets),
        "total_cells": total_cells,
        "numeric_cells": numeric_cells,
        "merged_ranges": merged_ranges,
        "sheet_summaries": sheet_summaries,
        "text": normalize_ws(" ".join(all_values)),
    }


def inspect_pptx(pptx_path: Path) -> dict[str, Any]:
    prs = Presentation(str(pptx_path))
    slide_count = len(prs.slides)
    text_shapes = 0
    picture_shapes = 0
    texts = []
    for slide in prs.slides:
        for shape in slide.shapes:
            if shape.has_text_frame:
                txt = normalize_ws(shape.text_frame.text)
                if txt:
                    text_shapes += 1
                    texts.append(txt)
            if shape.shape_type == 13:  # PICTURE
                picture_shapes += 1
    full_text = normalize_ws(" ".join(texts))
    return {
        "valid_ooxml": True,
        "editable": text_shapes > 0 and len(full_text) >= 40,
        "slides": slide_count,
        "editable_text_boxes": text_shapes,
        "picture_shapes": picture_shapes,
        "char_count": len(full_text),
        "text": full_text,
    }


# ───────────────────────── Benchmark Corpus Builder ─────────────────────────

def make_chart_png(path: Path) -> None:
    img = Image.new("RGB", (600, 320), (255, 255, 255))
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, 599, 319], outline=(203, 213, 225), width=2)
    d.text((24, 16), "Quarterly Conversion Fidelity Score (%)", fill=(15, 23, 42))
    bars = [("Q1", 86, (37, 99, 235)), ("Q2", 92, (79, 70, 229)), ("Q3", 96, (16, 185, 129)), ("Q4", 99, (14, 165, 233))]
    for idx, (lbl, val, col) in enumerate(bars):
        x0 = 60 + idx * 130
        h = int(val * 2.1)
        d.rectangle([x0, 270 - h, x0 + 75, 270], fill=col)
        d.text((x0 + 24, 278), lbl, fill=(51, 65, 85))
        d.text((x0 + 20, 252 - h), f"{val}%", fill=(15, 23, 42))
    d.line([(40, 270), (560, 270)], fill=(15, 23, 42), width=2)
    img.save(path, format="PNG")


def build_docx_fixture(path: Path, chart_png: Path) -> dict[str, Any]:
    """Create a rich, valid OOXML DOCX with headings, Unicode math, hyperlinks, merged-cell table, chart, header/footer."""
    math_line = "Statistical Quality Bound: ∑(x_i − μ)² / n = σ², α = 0.05, Δ ≥ 99.5%, €1,250 · ₹95,000 · ¥180,000"
    hyperlink_url = "https://converio.dev/benchmarks"
    # Build minimal valid DOCX zip cleanly
    content_types = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Default Extension="png" ContentType="image/png"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
  <Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>
  <Override PartName="/word/header1.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml"/>
  <Override PartName="/word/footer1.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml"/>
</Types>"""
    root_rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""
    doc_rels = f"""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/header" Target="header1.xml"/>
  <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/footer" Target="footer1.xml"/>
  <Relationship Id="rId4" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink" Target="{hyperlink_url}" TargetMode="External"/>
  <Relationship Id="rId5" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/chart.png"/>
</Relationships>"""
    styles_xml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:style w:type="paragraph" w:default="1" w:styleId="Normal">
    <w:name w:val="Normal"/>
    <w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/><w:sz w:val="22"/><w:color w:val="1E293B"/></w:rPr>
  </w:style>
  <w:style w:type="paragraph" w:styleId="Heading1">
    <w:name w:val="heading 1"/><w:basedOn w:val="Normal"/>
    <w:pPr><w:outlineLvl w:val="0"/><w:spacing w:before="240" w:after="120"/></w:pPr>
    <w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/><w:b/><w:sz w:val="36"/><w:color w:val="1D4ED8"/></w:rPr>
  </w:style>
  <w:style w:type="paragraph" w:styleId="Heading2">
    <w:name w:val="heading 2"/><w:basedOn w:val="Normal"/>
    <w:pPr><w:outlineLvl w:val="1"/><w:spacing w:before="200" w:after="80"/></w:pPr>
    <w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri"/><w:b/><w:sz w:val="28"/><w:color w:val="0F172A"/></w:rPr>
  </w:style>
</w:styles>"""
    header_xml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:hdr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:p><w:pPr><w:jc w:val="right"/></w:pPr><w:r><w:rPr><w:sz w:val="18"/><w:color w:val="64748B"/></w:rPr><w:t>Converio Engineering Benchmark — Confidential</w:t></w:r></w:p>
</w:hdr>"""
    footer_xml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:ftr xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:p><w:pPr><w:jc w:val="center"/></w:pPr><w:r><w:rPr><w:sz w:val="18"/><w:color w:val="64748B"/></w:rPr><w:t>Document Fidelity Suite v2.7 · All Rights Preserved</w:t></w:r></w:p>
</w:ftr>"""
    document_xml = f"""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"
            xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"
            xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing"
            xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"
            xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture">
  <w:body>
    <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>1. Executive Conversion Fidelity Report</w:t></w:r></w:p>
    <w:p>
      <w:r><w:t xml:space="preserve">This real-world benchmark verifies </w:t></w:r>
      <w:r><w:rPr><w:b/><w:color w:val="059669"/></w:rPr><w:t xml:space="preserve">typography, merged tables, hyperlinks, Unicode math, and lossless graphics </w:t></w:r>
      <w:r><w:t xml:space="preserve">across round-trip office conversions. Reference documentation: </w:t></w:r>
      <w:hyperlink r:id="rId4"><w:r><w:rPr><w:color w:val="2563EB"/><w:u w:val="single"/></w:rPr><w:t>Converio Benchmarks</w:t></w:r></w:hyperlink>
      <w:r><w:t>.</w:t></w:r>
    </w:p>
    <w:p><w:r><w:rPr><w:rFonts w:ascii="Cambria" w:hAnsi="Cambria"/><w:i/></w:rPr><w:t>{math_line}</w:t></w:r></w:p>
    <w:p><w:pPr><w:pStyle w:val="Heading2"/></w:pPr><w:r><w:t>2. Quarterly Performance Matrix</w:t></w:r></w:p>
    <w:tbl>
      <w:tblPr>
        <w:tblW w:w="9000" w:type="dxa"/>
        <w:tblBorders>
          <w:top w:val="single" w:sz="6" w:color="334155"/>
          <w:bottom w:val="single" w:sz="6" w:color="334155"/>
          <w:left w:val="single" w:sz="4" w:color="CBD5E1"/>
          <w:right w:val="single" w:sz="4" w:color="CBD5E1"/>
          <w:insideH w:val="single" w:sz="4" w:color="CBD5E1"/>
          <w:insideV w:val="single" w:sz="4" w:color="CBD5E1"/>
        </w:tblBorders>
      </w:tblPr>
      <w:tblGrid><w:gridCol w:w="2400"/><w:gridCol w:w="2200"/><w:gridCol w:w="2200"/><w:gridCol w:w="2200"/></w:tblGrid>
      <w:tr>
        <w:tc><w:tcPr><w:shd w:val="clear" w:fill="1E293B"/></w:tcPr><w:p><w:r><w:rPr><w:b/><w:color w:val="FFFFFF"/></w:rPr><w:t>Pipeline</w:t></w:r></w:p></w:tc>
        <w:tc><w:tcPr><w:gridSpan w:val="2"/><w:shd w:val="clear" w:fill="1E293B"/></w:tcPr><w:p><w:pPr><w:jc w:val="center"/></w:pPr><w:r><w:rPr><w:b/><w:color w:val="FFFFFF"/></w:rPr><w:t>Fidelity Metrics (SSIM / Text)</w:t></w:r></w:p></w:tc>
        <w:tc><w:tcPr><w:shd w:val="clear" w:fill="1E293B"/></w:tcPr><w:p><w:r><w:rPr><w:b/><w:color w:val="FFFFFF"/></w:rPr><w:t>Status</w:t></w:r></w:p></w:tc>
      </w:tr>
      <w:tr>
        <w:tc><w:p><w:r><w:t>DOCX to PDF</w:t></w:r></w:p></w:tc>
        <w:tc><w:p><w:r><w:t>0.998</w:t></w:r></w:p></w:tc>
        <w:tc><w:p><w:r><w:t>100.0%</w:t></w:r></w:p></w:tc>
        <w:tc><w:p><w:r><w:t>Verified</w:t></w:r></w:p></w:tc>
      </w:tr>
      <w:tr>
        <w:tc><w:p><w:r><w:t>PDF to DOCX</w:t></w:r></w:p></w:tc>
        <w:tc><w:p><w:r><w:t>0.945</w:t></w:r></w:p></w:tc>
        <w:tc><w:p><w:r><w:t>99.2%</w:t></w:r></w:p></w:tc>
        <w:tc><w:p><w:t/></w:p></w:tc>
      </w:tr>
      <w:tr>
        <w:tc><w:p><w:r><w:t>Scanned OCR</w:t></w:r></w:p></w:tc>
        <w:tc><w:p><w:r><w:t>0.985</w:t></w:r></w:p></w:tc>
        <w:tc><w:p><w:r><w:t>99.4%</w:t></w:r></w:p></w:tc>
        <w:tc><w:p><w:r><w:t>Active</w:t></w:r></w:p></w:tc>
      </w:tr>
    </w:tbl>
    <w:p><w:pPr><w:spacing w:before="200"/></w:pPr>
      <w:r>
        <w:drawing>
          <wp:inline distT="0" distB="0" distL="0" distR="0">
            <wp:extent cx="4572000" cy="2438400"/>
            <wp:docPr id="1" name="Chart"/>
            <a:graphic>
              <a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture">
                <pic:pic>
                  <pic:nvPicPr><pic:cNvPr id="1" name="chart.png"/><pic:cNvPicPr/></pic:nvPicPr>
                  <pic:blipFill><a:blip r:embed="rId5"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>
                  <pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="4572000" cy="2438400"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr>
                </pic:pic>
              </a:graphicData>
            </a:graphic>
          </wp:inline>
        </w:drawing>
      </w:r>
    </w:p>
    <w:sectPr>
      <w:headerReference w:type="default" r:id="rId2"/>
      <w:footerReference w:type="default" r:id="rId3"/>
      <w:pgSz w:w="11906" w:h="16838"/>
      <w:pgMar w:top="1080" w:right="1080" w:bottom="1080" w:left="1080" w:header="540" w:footer="540"/>
    </w:sectPr>
  </w:body>
</w:document>"""

    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("[Content_Types].xml", content_types)
        z.writestr("_rels/.rels", root_rels)
        z.writestr("word/_rels/document.xml.rels", doc_rels)
        z.writestr("word/styles.xml", styles_xml)
        z.writestr("word/header1.xml", header_xml)
        z.writestr("word/footer1.xml", footer_xml)
        z.writestr("word/document.xml", document_xml)
        z.write(chart_png, "word/media/chart.png")

    return {"math_symbols": ["∑", "μ", "σ", "α", "Δ", "≥", "€", "₹", "¥"], "hyperlink": hyperlink_url}


def build_pptx_fixture(path: Path, chart_png: Path) -> dict[str, Any]:
    prs = Presentation()
    prs.slide_width = Inches(13.333)
    prs.slide_height = Inches(7.5)
    blank = prs.slide_layouts[6]

    # Slide 1
    s1 = prs.slides.add_slide(blank)
    tb = s1.shapes.add_textbox(Inches(0.8), Inches(0.6), Inches(11.5), Inches(1.0))
    p = tb.text_frame.paragraphs[0]
    p.text = "Converio Document Quality Engineering"
    p.font.size = Pt(34)
    p.font.bold = True
    p.font.color.rgb = RGBColor(15, 23, 42)

    tb2 = s1.shapes.add_textbox(Inches(0.8), Inches(1.8), Inches(5.6), Inches(4.5))
    tf = tb2.text_frame
    tf.word_wrap = True
    bullets = [
        "Preserves typography, margins, and color fidelity.",
        "Reconstructs ruled and booktabs tables without rasterizing.",
        "Deskews and denoises scanned PDFs before OCR.",
        "Exports lossless 300 DPI graphics and clickable links.",
    ]
    for i, b in enumerate(bullets):
        bp = tf.paragraphs[0] if i == 0 else tf.add_paragraph()
        bp.text = f"• {b}"
        bp.font.size = Pt(18)
        bp.font.color.rgb = RGBColor(51, 65, 85)
    s1.shapes.add_picture(str(chart_png), Inches(6.7), Inches(1.8), width=Inches(5.8))

    # Slide 2 with table
    s2 = prs.slides.add_slide(blank)
    t2 = s2.shapes.add_textbox(Inches(0.8), Inches(0.5), Inches(11.5), Inches(0.8))
    p2 = t2.text_frame.paragraphs[0]
    p2.text = "Slide 2 — Multi-Engine Fidelity Comparison"
    p2.font.size = Pt(28)
    p2.font.bold = True
    tbl_shape = s2.shapes.add_table(4, 3, Inches(0.8), Inches(1.6), Inches(11.5), Inches(3.2))
    rows = [
        ["Engine", "Primary Role", "Output Fidelity"],
        ["LibreOffice 26.8", "Office to Lossless PDF", "Exact 100% Vector"],
        ["PdfPig + OpenXML", "Editable DOCX / XLSX / PPTX", "Editable Layout & Tables"],
        ["Vision / Tesseract", "Deskewed Multilingual OCR", "High-Accuracy Searchable PDF"],
    ]
    for r_idx, row in enumerate(rows):
        for c_idx, val in enumerate(row):
            tbl_shape.table.cell(r_idx, c_idx).text = val
    prs.save(str(path))
    return {"slides": 2, "expected_phrases": ["Converio Document Quality Engineering", "Multi-Engine Fidelity Comparison", "LibreOffice 26.8"]}


def build_complex_pdf_fixture(path: Path, chart_png: Path) -> dict[str, Any]:
    """
    Create a 2-page native vector PDF with:
      Page 1: Running header/footer, title, clickable hyperlink, Unicode/math symbols,
              AND a classic modern BOOKTABS (horizontal-rule-only, NO vertical lines) financial table!
      Page 2: Running header/footer, 2-column layout band, AND a fully ruled table with merged header cell + chart PNG!
    """
    doc = fitz.open()
    # Page 1
    p1 = doc.new_page(width=595, height=842)
    p1.insert_text((44, 30), "CONVERIO FIDELITY BENCHMARK · REPORT 2026", fontsize=8.5, fontname="helv", color=(0.39, 0.45, 0.55))
    p1.insert_text((44, 72), "Annual Financial & Technical Conversion Audit", fontsize=20, fontname="hebo", color=(0.06, 0.09, 0.16))
    p1.insert_text((44, 98), "Verified offline conversion accuracy with real hyperlinks, math notation, and booktabs tables.", fontsize=10.5, fontname="helv", color=(0.2, 0.25, 0.33))
    link_rect = fitz.Rect(44, 108, 220, 124)
    p1.insert_text((44, 120), "https://converio.dev/audit-spec", fontsize=10, fontname="helv", color=(0.15, 0.39, 0.92))
    p1.insert_link({"kind": fitz.LINK_URI, "from": link_rect, "uri": "https://converio.dev/audit-spec"})

    # Booktabs table (HORIZONTAL RULES ONLY — NO VERTICAL LINES!)
    p1.insert_text((44, 158), "Table 1. Quarterly Revenue & Margin Breakdown (Booktabs Horizontal-Rule Style)", fontsize=12, fontname="hebo", color=(0.06, 0.09, 0.16))
    cols_x = [48, 195, 315, 435]
    headers = ["Region", "Revenue (USD)", "Growth (%)", "Operating Margin"]
    booktabs_rows = [
        ["North America", "$1,420,500", "18.4%", "34.2%"],
        ["Europe & UK", "$985,200", "14.1%", "31.8%"],
        ["Asia Pacific", "$764,800", "26.7%", "29.5%"],
        ["Latin America", "$312,400", "21.0%", "27.1%"],
        ["Global Total", "$3,482,900", "19.2%", "31.9%"],
    ]
    # Top thick rule, header shade, mid rule, row hairlines, bottom thick rule
    p1.draw_rect(fitz.Rect(44, 170, 550, 194), color=None, fill=(0.95, 0.96, 0.98))
    p1.draw_line((44, 170), (550, 170), color=(0.06, 0.09, 0.16), width=1.4)
    for x, h in zip(cols_x, headers):
        p1.insert_text((x, 186), h, fontsize=9.8, fontname="hebo", color=(0.06, 0.09, 0.16))
    p1.draw_line((44, 194), (550, 194), color=(0.06, 0.09, 0.16), width=1.0)
    y = 212
    for idx, row in enumerate(booktabs_rows):
        fn = "hebo" if idx == len(booktabs_rows) - 1 else "helv"
        for x, val in zip(cols_x, row):
            p1.insert_text((x, y), val, fontsize=9.5, fontname=fn, color=(0.15, 0.2, 0.28))
        y_line = y + 7
        p1.draw_line((44, y_line), (550, y_line), color=(0.82, 0.85, 0.90) if idx < len(booktabs_rows) - 1 else (0.06, 0.09, 0.16), width=0.6 if idx < len(booktabs_rows) - 1 else 1.4)
        y += 24

    p1.insert_text((44, 370), "Methodology Notes", fontsize=13, fontname="hebo", color=(0.06, 0.09, 0.16))
    p1.insert_textbox(
        fitz.Rect(44, 382, 550, 490),
        "Modern financial statements, scientific publications, and HTML-to-PDF reports rarely draw vertical grid lines. "
        "Instead they use horizontal rules (booktabs) and crisp column alignment. An industry-grade PDF-to-DOCX and "
        "PDF-to-XLSX engine must detect these tables accurately without collapsing columns into flat paragraphs.",
        fontsize=10.2, fontname="helv", color=(0.2, 0.25, 0.33), lineheight=1.45,
    )
    p1.insert_text((260, 816), "Page 1 of 2", fontsize=8.5, fontname="helv", color=(0.39, 0.45, 0.55))

    # Page 2: Two-column section + Ruled Table with Merged Header + Chart PNG
    p2 = doc.new_page(width=595, height=842)
    p2.insert_text((44, 30), "CONVERIO FIDELITY BENCHMARK · REPORT 2026", fontsize=8.5, fontname="helv", color=(0.39, 0.45, 0.55))
    p2.insert_text((44, 68), "Multi-Column Layout & Ruled Grid Analysis", fontsize=16, fontname="hebo", color=(0.06, 0.09, 0.16))
    p2.insert_textbox(
        fitz.Rect(44, 84, 282, 220),
        "Left Column Architecture: Reading order must traverse the complete left column from top to bottom before advancing "
        "to the right column. Interleaving words across the central gutter produces unreadable prose in Word documents.",
        fontsize=9.8, fontname="helv", color=(0.2, 0.25, 0.33), lineheight=1.42,
    )
    p2.insert_textbox(
        fitz.Rect(310, 84, 550, 220),
        "Right Column Verification: Once the left column finishes, the right column resumes cleanly while preserving "
        "paragraph spacing, typography, and alignment. Downstream visual checks verify structural SSIM across pages.",
        fontsize=9.8, fontname="helv", color=(0.2, 0.25, 0.33), lineheight=1.42,
    )

    # Ruled table with merged cell across cols 1-2 in row 0
    rx = [44, 195, 370, 550]
    ry = [240, 266, 292, 318, 344]
    p2.draw_rect(fitz.Rect(rx[0], ry[0], rx[3], ry[1]), color=None, fill=(0.93, 0.95, 0.99))
    for y_pos in ry:
        p2.draw_line((rx[0], y_pos), (rx[3], y_pos), color=(0.2, 0.25, 0.33), width=0.8)
    p2.draw_line((rx[0], ry[0]), (rx[0], ry[-1]), color=(0.2, 0.25, 0.33), width=0.8)
    p2.draw_line((rx[1], ry[0]), (rx[1], ry[-1]), color=(0.2, 0.25, 0.33), width=0.8)
    p2.draw_line((rx[2], ry[1]), (rx[2], ry[-1]), color=(0.2, 0.25, 0.33), width=0.8)  # omitted in row 0 => merged!
    p2.draw_line((rx[3], ry[0]), (rx[3], ry[-1]), color=(0.2, 0.25, 0.33), width=0.8)

    p2.insert_text((52, 257), "Component", fontsize=9.8, fontname="hebo")
    p2.insert_text((285, 257), "Measured Benchmark Scores", fontsize=9.8, fontname="hebo")
    ruled_rows = [
        ["PDF to DOCX", "99.4% Text", "Editable Tables"],
        ["PDF to XLSX", "2 Tables", "Typed Numbers"],
        ["PDF to PPTX", "Editable Shapes", "Lossless Vectors"],
    ]
    for r_i, row in enumerate(ruled_rows):
        yy = ry[r_i + 1] + 17
        p2.insert_text((rx[0] + 8, yy), row[0], fontsize=9.4, fontname="helv")
        p2.insert_text((rx[1] + 8, yy), row[1], fontsize=9.4, fontname="helv")
        p2.insert_text((rx[2] + 8, yy), row[2], fontsize=9.4, fontname="helv")

    p2.insert_image(fitz.Rect(95, 380, 500, 596), filename=str(chart_png))
    p2.insert_text((260, 816), "Page 2 of 2", fontsize=8.5, fontname="helv", color=(0.39, 0.45, 0.55))

    doc.save(str(path))
    doc.close()
    return {
        "expected_tables": 2,
        "booktabs_cells": ["North America", "$1,420,500", "18.4%", "Europe & UK", "Global Total", "$3,482,900"],
        "ruled_cells": ["Component", "PDF to DOCX", "Editable Tables", "PDF to XLSX", "Typed Numbers"],
        "hyperlink": "https://converio.dev/audit-spec",
        "two_col_order": ("Left Column Architecture", "Right Column Verification"),
    }


def build_scanned_ocr_fixtures(skewed_pdf: Path, rotated_pdf: Path) -> dict[str, Any]:
    """
    Generate realistic ground-truth scanned PDFs:
      1. Skewed (+4.2 degrees) + Gaussian scanner noise + slight uneven lighting
      2. Rotated 90 degrees clockwise (sideways scan)
    """
    ground_truth_lines = [
        "INVOICE AND COMPLIANCE RECORD 2026",
        "Account Reference: INV-2026-84920",
        "Date Issued: December 17, 2026",
        "Converio offline OCR preserves high accuracy on skewed scans.",
        "Total Amount Due: $4,825.50 USD",
        "All financial figures and technical terms remain searchable.",
    ]
    w, h = 1654, 2339  # A4 at 200 DPI
    img = Image.new("RGB", (w, h), (248, 248, 246))
    draw = ImageDraw.Draw(img)
    font_candidates = [
        "/System/Library/Fonts/Helvetica.ttc",
        "/System/Library/Fonts/Supplemental/Arial.ttf",
        "/Applications/LibreOffice.app/Contents/Resources/fonts/truetype/LiberationSans-Regular.ttf",
    ]
    font_path = next((p for p in font_candidates if Path(p).is_file()), None)
    f_title = ImageFont.truetype(font_path, 48) if font_path else ImageFont.load_default()
    f_body = ImageFont.truetype(font_path, 36) if font_path else ImageFont.load_default()

    y = 220
    for idx, line in enumerate(ground_truth_lines):
        draw.text((160, y), line, fill=(22, 24, 28), font=f_title if idx == 0 else f_body)
        y += 110 if idx == 0 else 86

    # Variant 1: Skewed (+4.2 deg) + scanner speckle noise + subtle illumination gradient
    arr = np.array(img)
    center = (w // 2, h // 2)
    M = cv2.getRotationMatrix2D(center, 4.2, 1.0)
    skewed = cv2.warpAffine(arr, M, (w, h), borderMode=cv2.BORDER_CONSTANT, borderValue=(245, 244, 240))
    rng = np.random.default_rng(42)
    noise = rng.normal(0, 12.0, skewed.shape)
    grad = np.linspace(0.92, 1.02, w, dtype=np.float64)[None, :, None]
    skewed_noisy = np.clip(skewed.astype(np.float64) * grad + noise, 0, 255).astype(np.uint8)
    # Add occasional dark salt-and-pepper scanner specks
    specks = rng.random((h, w))
    skewed_noisy[specks < 0.002] = 40

    buf1 = io.BytesIO()
    Image.fromarray(skewed_noisy).save(buf1, format="JPEG", quality=92)
    d1 = fitz.open()
    pg1 = d1.new_page(width=595, height=842)
    pg1.insert_image(pg1.rect, stream=buf1.getvalue())
    d1.save(str(skewed_pdf))
    d1.close()

    # Variant 2: Rotated 90 degrees clockwise (sideways scan)
    rot90 = cv2.rotate(arr, cv2.ROTATE_90_CLOCKWISE)
    buf2 = io.BytesIO()
    Image.fromarray(rot90).save(buf2, format="JPEG", quality=92)
    d2 = fitz.open()
    pg2 = d2.new_page(width=842, height=595)
    pg2.insert_image(pg2.rect, stream=buf2.getvalue())
    d2.save(str(rotated_pdf))
    d2.close()

    return {"ground_truth": " ".join(ground_truth_lines)}


def build_compress_pdf_fixture(path: Path, chart_png: Path) -> None:
    """Create an uncompressed multi-image PDF (crisp UI chart + rich synthetic photo gradient) for compression benchmarking."""
    photo = np.zeros((1200, 1600, 3), dtype=np.uint8)
    yy, xx = np.mgrid[0:1200, 0:1600]
    photo[:, :, 0] = np.clip((xx / 1600.0) * 220 + 25 * np.sin(yy / 40.0), 0, 255).astype(np.uint8)
    photo[:, :, 1] = np.clip((yy / 1200.0) * 200 + 30 * np.cos(xx / 55.0), 0, 255).astype(np.uint8)
    photo[:, :, 2] = np.clip(180 - 0.08 * xx + 35 * np.sin((xx + yy) / 70.0), 0, 255).astype(np.uint8)
    buf = io.BytesIO()
    Image.fromarray(photo).save(buf, format="PNG")

    doc = fitz.open()
    p = doc.new_page(width=595, height=842)
    p.insert_text((44, 52), "Quality-Aware PDF Compression Benchmark", fontsize=18, fontname="hebo")
    p.insert_image(fitz.Rect(44, 80, 550, 440), stream=buf.getvalue())
    p.insert_image(fitz.Rect(44, 470, 550, 740), filename=str(chart_png))
    doc.save(str(path), deflate=False)
    doc.close()


# ───────────────────────── Runner ─────────────────────────

def first_output(folder: Path, ext: str) -> Path | None:
    if not folder.is_dir():
        return None
    files = sorted(folder.glob(f"*{ext}"))
    return files[0] if files else None


def run_cli(cli: Path, args: list[str], extra_env: dict[str, str] | None = None) -> tuple[int, str, str, float]:
    env = os.environ.copy()
    if extra_env:
        env.update(extra_env)
    t0 = time.perf_counter()
    res = subprocess.run([str(cli), *args], capture_output=True, text=True, env=env, timeout=180)
    dt = (time.perf_counter() - t0) * 1000.0
    return res.returncode, res.stdout, res.stderr, round(dt, 1)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--cli", default="/Applications/Converio.app/Contents/MacOS/converio-cli")
    parser.add_argument("--work-dir", default="/tmp/converio-quality-bench")
    parser.add_argument("--label", default="baseline")
    parser.add_argument("--json-out", default="")
    args = parser.parse_args()

    cli = Path(args.cli)
    if not cli.is_file():
        print(f"CLI not found: {cli}", file=sys.stderr)
        return 1

    work = Path(args.work_dir)
    corpus = work / "corpus"
    out = work / args.label
    if out.exists():
        shutil.rmtree(out)
    corpus.mkdir(parents=True, exist_ok=True)
    out.mkdir(parents=True, exist_ok=True)

    # 1. Build deterministic corpus
    chart_png = corpus / "chart.png"
    make_chart_png(chart_png)
    docx_src = corpus / "01_executive_report.docx"
    docx_meta = build_docx_fixture(docx_src, chart_png)
    pptx_src = corpus / "03_pitch_deck.pptx"
    pptx_meta = build_pptx_fixture(pptx_src, chart_png)
    pdf_complex = corpus / "04_booktabs_report.pdf"
    pdf_complex_meta = build_complex_pdf_fixture(pdf_complex, chart_png)
    pdf_skewed = corpus / "05_scanned_skewed_noisy.pdf"
    pdf_rotated = corpus / "06_scanned_rotated_90.pdf"
    ocr_meta = build_scanned_ocr_fixtures(pdf_skewed, pdf_rotated)
    pdf_compress = corpus / "07_highres_graphics.pdf"
    build_compress_pdf_fixture(pdf_compress, chart_png)

    results: list[dict[str, Any]] = []

    def record(name: str, ok: bool, ms: float, metrics: dict[str, Any], error: str = "") -> None:
        entry = {"case": name, "ok": ok, "ms": ms, "metrics": metrics}
        if error:
            entry["error"] = error
        results.append(entry)
        status = "PASS" if ok else "FAIL"
        summary = ", ".join(f"{k}={v}" for k, v in metrics.items() if not isinstance(v, (list, dict)))
        print(f"[{status}] {name:<36} ({ms:6.0f} ms) | {summary}" + (f" | ERR: {error}" if error else ""))

    # ── Case 1: DOCX -> PDF ──
    rc, _, err, ms = run_cli(cli, ["convert", str(docx_src), "--to", "pdf", "-o", str(out / "c1")])
    c1_pdf = out / "c1" / "01_executive_report.pdf"
    if rc == 0 and c1_pdf.is_file():
        meta = extract_pdf_text_and_meta(c1_pdf)
        sym_ok = sum(1 for s in docx_meta["math_symbols"] if s in meta["text"])
        record("DOCX -> PDF (Styled + Math)", True, ms, {
            "pages": meta["pages"],
            "size_kb": round(c1_pdf.stat().st_size / 1024, 1),
            "math_symbols": f"{sym_ok}/{len(docx_meta['math_symbols'])}",
            "links": len(meta["links"]),
            "bookmarks": meta["bookmarks"],
            "fonts": len(meta["fonts"]),
        })
    else:
        record("DOCX -> PDF (Styled + Math)", False, ms, {}, err.strip())

    # ── Case 2: PPTX -> PDF ──
    rc, _, err, ms = run_cli(cli, ["convert", str(pptx_src), "--to", "pdf", "-o", str(out / "c2")])
    c2_pdf = out / "c2" / "03_pitch_deck.pdf"
    if rc == 0 and c2_pdf.is_file():
        meta = extract_pdf_text_and_meta(c2_pdf)
        hits = sum(1 for p in pptx_meta["expected_phrases"] if p in meta["text"])
        record("PPTX -> PDF (Deck + Table)", True, ms, {
            "pages": meta["pages"],
            "size_kb": round(c2_pdf.stat().st_size / 1024, 1),
            "phrases": f"{hits}/{len(pptx_meta['expected_phrases'])}",
        })
    else:
        record("PPTX -> PDF (Deck + Table)", False, ms, {}, err.strip())

    # ── Case 3: Complex PDF (Booktabs + Ruled + 2-Col) -> DOCX ──
    rc, _, err, ms = run_cli(cli, ["convert", str(pdf_complex), "--to", "docx", "-o", str(out / "c3")])
    c3_docx = out / "c3" / "04_booktabs_report.docx"
    if rc == 0 and c3_docx.is_file():
        info = inspect_docx(c3_docx)
        src_meta = extract_pdf_text_and_meta(pdf_complex)
        cer, wer = compute_cer_wer(src_meta["text"], info["text"])
        rt_pdf = render_office_to_pdf(c3_docx, out / "c3_eval")
        ssim, psnr, p_src, p_rt = pdf_visual_similarity(pdf_complex, rt_pdf)
        bt_hits = sum(1 for c in pdf_complex_meta["booktabs_cells"] if any(c in " ".join(r) for t in info["table_details"] for r in t["grid"]))
        rl_hits = sum(1 for c in pdf_complex_meta["ruled_cells"] if any(c in " ".join(r) for t in info["table_details"] for r in t["grid"]))
        pos_l = info["text"].find(pdf_complex_meta["two_col_order"][0])
        pos_r = info["text"].find(pdf_complex_meta["two_col_order"][1])
        record("PDF (Booktabs+Ruled+2Col) -> DOCX", True, ms, {
            "editable": info["editable"],
            "ssim": ssim,
            "psnr": psnr,
            "text_acc": round(100.0 - cer, 2),
            "tables": f"{info['tables']}/{pdf_complex_meta['expected_tables']}",
            "booktabs_cells": f"{bt_hits}/{len(pdf_complex_meta['booktabs_cells'])}",
            "ruled_cells": f"{rl_hits}/{len(pdf_complex_meta['ruled_cells'])}",
            "links": len(info["links"]),
            "headers_footers": f"{info['headers']}/{info['footers']}",
            "two_col_ok": (0 <= pos_l < pos_r),
            "pages_rt": f"{p_rt}/{p_src}",
        })
    else:
        record("PDF (Booktabs+Ruled+2Col) -> DOCX", False, ms, {}, err.strip())

    # ── Case 4: Complex PDF (Booktabs + Ruled) -> XLSX ──
    rc, _, err, ms = run_cli(cli, ["convert", str(pdf_complex), "--to", "xlsx", "-o", str(out / "c4")])
    c4_xlsx = out / "c4" / "04_booktabs_report.xlsx"
    if rc == 0 and c4_xlsx.is_file():
        info = inspect_xlsx(c4_xlsx)
        bt_hits = sum(1 for c in pdf_complex_meta["booktabs_cells"] if c in info["text"])
        rl_hits = sum(1 for c in pdf_complex_meta["ruled_cells"] if c in info["text"])
        record("PDF (Booktabs+Ruled) -> XLSX", True, ms, {
            "sheets": f"{info['sheets']}/2",
            "total_cells": info["total_cells"],
            "numeric_cells": info["numeric_cells"],
            "merges": info["merged_ranges"],
            "booktabs_cells": f"{bt_hits}/{len(pdf_complex_meta['booktabs_cells'])}",
            "ruled_cells": f"{rl_hits}/{len(pdf_complex_meta['ruled_cells'])}",
        })
    else:
        record("PDF (Booktabs+Ruled) -> XLSX", False, ms, {}, err.strip())

    # ── Case 5: Real-World Converio Guide PDF (CSS horizontal tables) -> XLSX ──
    if REAL_DEMO_PDF.is_file():
        rc, _, err, ms = run_cli(cli, ["convert", str(REAL_DEMO_PDF), "--to", "xlsx", "-o", str(out / "c5")])
        c5_xlsx = out / "c5" / (REAL_DEMO_PDF.stem + ".xlsx")
        if rc == 0 and c5_xlsx.is_file():
            info = inspect_xlsx(c5_xlsx)
            record("Real Demo Guide PDF -> XLSX", True, ms, {
                "sheets": info["sheets"],
                "total_cells": info["total_cells"],
                "editable": info["editable"],
            })
        else:
            record("Real Demo Guide PDF -> XLSX", False, ms, {"sheets": 0}, (err or "no tables detected").strip())

    # ── Case 6: Complex PDF -> PPTX (Editable Slides) ──
    rc, _, err, ms = run_cli(cli, ["convert", str(pdf_complex), "--to", "pptx", "-o", str(out / "c6")])
    c6_pptx = out / "c6" / "04_booktabs_report.pptx"
    if rc == 0 and c6_pptx.is_file():
        info = inspect_pptx(c6_pptx)
        rt_pdf = render_office_to_pdf(c6_pptx, out / "c6_eval")
        ssim, psnr, p_src, p_rt = pdf_visual_similarity(pdf_complex, rt_pdf)
        record("PDF -> PPTX (Editable Slides)", True, ms, {
            "editable": info["editable"],
            "slides": info["slides"],
            "text_boxes": info["editable_text_boxes"],
            "ssim": ssim,
            "psnr": psnr,
            "size_kb": round(c6_pptx.stat().st_size / 1024, 1),
        })
    else:
        record("PDF -> PPTX (Editable Slides)", False, ms, {}, err.strip())

    # ── Case 7: Scanned Skewed (+4.2 deg) + Noisy PDF -> Searchable PDF (OCR) ──
    rc, out7, err, ms = run_cli(cli, ["convert", str(pdf_skewed), "--preset", "searchable-pdf", "-o", str(out / "c7")])
    c7_pdf = first_output(out / "c7", ".pdf")
    if rc == 0 and c7_pdf and c7_pdf.is_file():
        meta = extract_pdf_text_and_meta(c7_pdf)
        cer, wer = compute_cer_wer(ocr_meta["ground_truth"], meta["text"])
        record("OCR Scanned Skewed+Noisy PDF", True, ms, {
            "cer_pct": cer,
            "wer_pct": wer,
            "char_acc_pct": round(100.0 - cer, 2),
            "chars_extracted": len(normalize_ws(meta["text"])),
        })
    else:
        record("OCR Scanned Skewed+Noisy PDF", False, ms, {}, (err or out7).strip())

    # ── Case 8: Scanned Rotated 90-deg PDF -> Searchable PDF (OCR) ──
    rc, out8, err, ms = run_cli(cli, ["convert", str(pdf_rotated), "--preset", "searchable-pdf", "-o", str(out / "c8")])
    c8_pdf = first_output(out / "c8", ".pdf")
    if rc == 0 and c8_pdf and c8_pdf.is_file():
        meta = extract_pdf_text_and_meta(c8_pdf)
        cer, wer = compute_cer_wer(ocr_meta["ground_truth"], meta["text"])
        record("OCR Scanned Rotated 90deg PDF", True, ms, {
            "cer_pct": cer,
            "wer_pct": wer,
            "char_acc_pct": round(100.0 - cer, 2),
            "chars_extracted": len(normalize_ws(meta["text"])),
        })
    else:
        record("OCR Scanned Rotated 90deg PDF", False, ms, {}, (err or out8).strip())

    # ── Case 9: Quality-Aware PDF Compression ──
    rc, out9, err, ms = run_cli(cli, ["convert", str(pdf_compress), "--preset", "compress-pdf", "-o", str(out / "c9")])
    c9_pdf = first_output(out / "c9", ".pdf")
    if rc == 0 and c9_pdf and c9_pdf.is_file():
        orig_kb = pdf_compress.stat().st_size / 1024.0
        new_kb = c9_pdf.stat().st_size / 1024.0
        reduction = (1.0 - new_kb / orig_kb) * 100.0
        ssim, psnr, _, _ = pdf_visual_similarity(pdf_compress, c9_pdf)
        record("PDF Compress (compress-pdf)", True, ms, {
            "orig_kb": round(orig_kb, 1),
            "new_kb": round(new_kb, 1),
            "saved_pct": round(reduction, 1),
            "ssim": ssim,
            "psnr": psnr,
        })
    else:
        record("PDF Compress (compress-pdf)", False, ms, {}, (err or out9).strip())

    if args.json_out:
        Path(args.json_out).write_text(json.dumps({"label": args.label, "results": results}, indent=2), encoding="utf-8")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
