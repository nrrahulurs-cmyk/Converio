#!/usr/bin/env python3
"""
Generate a publication-grade, print-ready A4 editorial PDF for the
Converio Project Demonstration Guide using HTML5 + CSS @page + native SVG
rendered via headless Google Chrome.
"""

from __future__ import annotations

import base64
import html
import os
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DOCS_DIR = ROOT / "docs"
SHOTS_DIR = DOCS_DIR / "screenshots"
ICON_SVG_PATH = ROOT / "src" / "Converio.App" / "Assets" / "Icons" / "filee.svg"
OUTPUT_PDF = DOCS_DIR / "Converio-Project-Demonstration-Guide.pdf"
CHROME_BIN = Path("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")


def img_data_uri(name: str) -> str:
    path = SHOTS_DIR / name
    if not path.is_file():
        raise FileNotFoundError(f"Missing screenshot: {path}")
    raw = path.read_bytes()
    b64 = base64.b64encode(raw).decode("ascii")
    return f"data:image/png;base64,{b64}"


def load_icon_svg(size_px: int = 84) -> str:
    svg = ICON_SVG_PATH.read_text(encoding="utf-8").strip()
    svg = svg.replace('width="512" height="512"', f'width="{size_px}" height="{size_px}"')
    return svg


def page_header(section_num: str, section_title: str) -> str:
    return f"""
    <header class="running-header">
      <div class="rh-left">
        <span class="rh-dot"></span>
        <span class="rh-brand">CONVERIO</span>
        <span class="rh-sep">/</span>
        <span class="rh-doc">Project Demonstration Dossier</span>
      </div>
      <div class="rh-right">{section_num} &middot; {html.escape(section_title)}</div>
    </header>
    """


def page_footer(page_num: int, total_pages: int) -> str:
    return f"""
    <footer class="running-footer">
      <div class="rf-left">Converio v2.7.0 &middot; Offline Java 21 LTS + .NET 10 Hybrid Suite &middot; MIT License (derived from KnifeLemon/Filee)</div>
      <div class="rf-right">{page_num:02d} <span>/ {total_pages:02d}</span></div>
    </footer>
    """


def architecture_svg() -> str:
    return """
    <svg class="diagram-svg" viewBox="0 0 920 310" xmlns="http://www.w3.org/2000/svg">
      <defs>
        <marker id="arr-blue" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6.5" markerHeight="6.5" orient="auto-start-reverse">
          <path d="M 0 1 L 10 5 L 0 9 z" fill="#2563EB"/>
        </marker>
        <marker id="arr-indigo" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6.5" markerHeight="6.5" orient="auto-start-reverse">
          <path d="M 0 1 L 10 5 L 0 9 z" fill="#6D64D8"/>
        </marker>
        <marker id="arr-slate" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6.5" markerHeight="6.5" orient="auto-start-reverse">
          <path d="M 0 1 L 10 5 L 0 9 z" fill="#64748B"/>
        </marker>
        <marker id="arr-green" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6.5" markerHeight="6.5" orient="auto-start-reverse">
          <path d="M 0 1 L 10 5 L 0 9 z" fill="#059669"/>
        </marker>
      </defs>

      <!-- Background subtle zone for Java 21 Bundled Runtime -->
      <rect x="526" y="10" width="382" height="192" rx="12" fill="#F5F3FF" stroke="#C4B5FD" stroke-width="1.3" stroke-dasharray="5 4"/>
      <text x="540" y="29" font-size="9.6" font-weight="700" fill="#5B21B6" letter-spacing="0.3">BUNDLED JLINK JAVA 21 LTS RUNTIME (47 MB &middot; ZERO HOST JDK)</text>

      <!-- Node 1: User Shell / macOS -->
      <rect x="12" y="68" width="176" height="140" rx="10" fill="#0F172A"/>
      <text x="28" y="96" font-size="10" font-weight="700" fill="#38BDF8" letter-spacing="0.6">USER INTERFACES</text>
      <text x="28" y="118" font-size="13.5" font-weight="700" fill="#FFFFFF">macOS Finder &amp; UI</text>
      <line x1="28" y1="130" x2="172" y2="130" stroke="#334155" stroke-width="1"/>
      <text x="28" y="149" font-size="10.5" fill="#CBD5E1">&bull; Radial Donut (&#8997; + Drag)</text>
      <text x="28" y="167" font-size="10.5" fill="#CBD5E1">&bull; Avalonia Desktop App</text>
      <text x="28" y="185" font-size="10.5" fill="#CBD5E1">&bull; Offline CLI (converio)</text>

      <!-- Arrow 1 -> 2 -->
      <line x1="188" y1="138" x2="228" y2="138" stroke="#2563EB" stroke-width="2" marker-end="url(#arr-blue)"/>

      <!-- Node 2: .NET 10 Control Plane -->
      <rect x="234" y="42" width="212" height="192" rx="10" fill="#FFFFFF" stroke="#2563EB" stroke-width="1.8"/>
      <rect x="234" y="42" width="212" height="32" rx="10" fill="#EFF6FF"/>
      <rect x="234" y="64" width="212" height="10" fill="#EFF6FF"/>
      <text x="250" y="62" font-size="11" font-weight="700" fill="#1D4ED8">.NET 10 CONTROL PLANE (C#)</text>
      <text x="250" y="95" font-size="12" font-weight="700" fill="#0F172A">Converio.Core &amp; App</text>
      <text x="250" y="114" font-size="10.5" fill="#475569">&bull; JobQueue &amp; IOutputAllocator</text>
      <text x="250" y="131" font-size="10.5" fill="#475569">&bull; EngineRegistry &amp; IConverter</text>
      <text x="250" y="148" font-size="10.5" fill="#475569">&bull; JavaRoutePlanBackend</text>
      <text x="250" y="165" font-size="10.5" fill="#475569">&bull; JavaEngineConverter</text>
      <rect x="250" y="182" width="180" height="36" rx="6" fill="#ECFDF5" stroke="#A7F3D0" stroke-width="1"/>
      <text x="260" y="198" font-size="9.5" font-weight="700" fill="#047857">ZERO-NETWORK INVARIANT</text>
      <text x="260" y="211" font-size="9" fill="#065F46">Verified by CleanNoNetworkTests</text>

      <!-- IPC Arrows to Java Planner & Engine -->
      <path d="M 446 92 L 542 92" stroke="#6D64D8" stroke-width="2" marker-end="url(#arr-indigo)" marker-start="url(#arr-indigo)"/>
      <rect x="453" y="72" width="80" height="16" rx="3" fill="#FFFFFF"/>
      <text x="493" y="83" text-anchor="middle" font-size="8.8" font-weight="700" fill="#5B21B6">NDJSON stdio</text>

      <path d="M 446 158 L 542 158" stroke="#6D64D8" stroke-width="2" marker-end="url(#arr-indigo)" marker-start="url(#arr-indigo)"/>
      <rect x="453" y="138" width="80" height="16" rx="3" fill="#FFFFFF"/>
      <text x="493" y="149" text-anchor="middle" font-size="8.8" font-weight="700" fill="#5B21B6">IPC + Progress</text>

      <!-- Node 3A: Java 21 Planner -->
      <rect x="546" y="48" width="346" height="68" rx="8" fill="#FFFFFF" stroke="#6D64D8" stroke-width="1.6"/>
      <rect x="546" y="48" width="6" height="68" rx="3" fill="#6D64D8"/>
      <text x="564" y="69" font-size="12" font-weight="700" fill="#0F172A">Java 21 Route Planner  <tspan font-weight="600" fill="#6D64D8" font-size="10.5">converio-planner.jar</tspan></text>
      <text x="564" y="88" font-size="10.2" fill="#475569">Dijkstra Multi-Hop Shortest-Path Graph &middot; PriorityQueue</text>
      <text x="564" y="104" font-size="10" font-weight="600" fill="#059669">795 / 795 Live Queries — 100% Bit-for-Bit Parity with C#</text>

      <!-- Node 3B: Java 21 Engine -->
      <rect x="546" y="128" width="346" height="68" rx="8" fill="#FFFFFF" stroke="#6D64D8" stroke-width="1.6"/>
      <rect x="546" y="128" width="6" height="68" rx="3" fill="#6D64D8"/>
      <text x="564" y="149" font-size="12" font-weight="700" fill="#0F172A">Java 21 Conversion Engine  <tspan font-weight="600" fill="#6D64D8" font-size="10.5">converio-engine.jar</tspan></text>
      <text x="564" y="168" font-size="10.2" fill="#475569">ImageIO + Lanczos-3 + EXIF + Median-Cut GIF + Jackson/DOM</text>
      <text x="564" y="184" font-size="10" font-weight="600" fill="#059669">PNG/JPG/TIFF/GIF/BMP/WebP &amp; JSON/YAML/XML/CSV</text>

      <!-- Arrow to Preserved Native Engines -->
      <path d="M 332 234 L 332 264 L 542 264" fill="none" stroke="#64748B" stroke-width="1.8" marker-end="url(#arr-slate)"/>
      <text x="342" y="256" font-size="8.6" font-weight="600" fill="#475569">IConverter Fallback / Specialized Formats</text>

      <!-- Node 4: Preserved Native Engines -->
      <rect x="546" y="226" width="346" height="72" rx="8" fill="#F8FAFC" stroke="#CBD5E1" stroke-width="1.4"/>
      <rect x="546" y="226" width="6" height="72" rx="3" fill="#0EA5E9"/>
      <text x="564" y="247" font-size="11.5" font-weight="700" fill="#0F172A">Preserved Native &amp; External Engines</text>
      <text x="564" y="266" font-size="10.2" fill="#334155">LibreOffice 26.8 (Lossless PDF) &middot; PDFium (300 DPI) &middot; ImageMagick</text>
      <text x="564" y="283" font-size="10.2" fill="#334155">FFmpeg 9.0 (Audio/Video) &middot; Pandoc 3.14 &middot; Ghostscript 10.8</text>
    </svg>
    """


def sequence_svg() -> str:
    return """
    <svg class="diagram-svg" viewBox="0 0 920 268" xmlns="http://www.w3.org/2000/svg">
      <defs>
        <marker id="seq-r" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto">
          <path d="M 0 1 L 10 5 L 0 9 z" fill="#2563EB"/>
        </marker>
        <marker id="seq-p" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto">
          <path d="M 0 1 L 10 5 L 0 9 z" fill="#6D64D8"/>
        </marker>
        <marker id="seq-g" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="6" markerHeight="6" orient="auto">
          <path d="M 0 1 L 10 5 L 0 9 z" fill="#059669"/>
        </marker>
      </defs>

      <!-- Actor boxes -->
      <g font-family="-apple-system, BlinkMacSystemFont, Helvetica Neue, sans-serif">
        <rect x="16" y="8" width="144" height="36" rx="7" fill="#0F172A"/>
        <text x="88" y="30" text-anchor="middle" font-size="11" font-weight="700" fill="#FFFFFF">Finder / Donut UI</text>

        <rect x="200" y="8" width="156" height="36" rx="7" fill="#EFF6FF" stroke="#2563EB" stroke-width="1.4"/>
        <text x="278" y="30" text-anchor="middle" font-size="10.8" font-weight="700" fill="#1D4ED8">C# JavaEngineConverter</text>

        <rect x="396" y="8" width="152" height="36" rx="7" fill="#F5F3FF" stroke="#6D64D8" stroke-width="1.4"/>
        <text x="472" y="30" text-anchor="middle" font-size="10.8" font-weight="700" fill="#5B21B6">StdioEngineServer</text>

        <rect x="588" y="8" width="154" height="36" rx="7" fill="#F5F3FF" stroke="#6D64D8" stroke-width="1.4"/>
        <text x="665" y="30" text-anchor="middle" font-size="10.8" font-weight="700" fill="#5B21B6">BoundedExecutor</text>

        <rect x="780" y="8" width="128" height="36" rx="7" fill="#ECFDF5" stroke="#059669" stroke-width="1.4"/>
        <text x="844" y="30" text-anchor="middle" font-size="10.8" font-weight="700" fill="#047857">ConverterRegistry</text>
      </g>

      <!-- Lifelines -->
      <line x1="88" y1="44" x2="88" y2="256" stroke="#CBD5E1" stroke-width="1.4" stroke-dasharray="4 4"/>
      <line x1="278" y1="44" x2="278" y2="256" stroke="#BFDBFE" stroke-width="1.4" stroke-dasharray="4 4"/>
      <line x1="472" y1="44" x2="472" y2="256" stroke="#DDD6FE" stroke-width="1.4" stroke-dasharray="4 4"/>
      <line x1="665" y1="44" x2="665" y2="256" stroke="#DDD6FE" stroke-width="1.4" stroke-dasharray="4 4"/>
      <line x1="844" y1="44" x2="844" y2="256" stroke="#A7F3D0" stroke-width="1.4" stroke-dasharray="4 4"/>

      <!-- Step 1 -->
      <line x1="88" y1="70" x2="272" y2="70" stroke="#2563EB" stroke-width="1.7" marker-end="url(#seq-r)"/>
      <text x="180" y="64" text-anchor="middle" font-size="9.8" font-weight="600" fill="#1E293B">1. Drop file on Donut slice</text>

      <!-- Step 2 -->
      <line x1="278" y1="98" x2="466" y2="98" stroke="#6D64D8" stroke-width="1.7" marker-end="url(#seq-p)"/>
      <rect x="282" y="81" width="184" height="14" rx="3" fill="#FFFFFF"/>
      <text x="374" y="91" text-anchor="middle" font-size="8.5" font-family="SF Mono, Menlo, monospace" fill="#5B21B6">{"op":"convert","stream":true}</text>

      <!-- Step 3 -->
      <line x1="472" y1="126" x2="659" y2="126" stroke="#6D64D8" stroke-width="1.7" marker-end="url(#seq-p)"/>
      <rect x="476" y="109" width="184" height="14" rx="3" fill="#FFFFFF"/>
      <text x="568" y="119" text-anchor="middle" font-size="8.8" font-weight="600" fill="#334155">submit() [BoundedQueue + Sem]</text>

      <!-- Step 4 -->
      <line x1="665" y1="154" x2="838" y2="154" stroke="#059669" stroke-width="1.7" marker-end="url(#seq-g)"/>
      <rect x="670" y="137" width="168" height="14" rx="3" fill="#FFFFFF"/>
      <text x="754" y="147" text-anchor="middle" font-size="8.8" font-weight="600" fill="#047857">dispatch(from, to) [O(1) Map]</text>

      <!-- Step 5: Progress stream -->
      <line x1="844" y1="184" x2="284" y2="184" stroke="#6D64D8" stroke-width="1.5" stroke-dasharray="5 3" marker-end="url(#seq-p)"/>
      <rect x="448" y="170" width="246" height="16" rx="3" fill="#FFFFFF"/>
      <text x="571" y="181" text-anchor="middle" font-size="9.2" font-family="SF Mono, Menlo, monospace" fill="#5B21B6">{"type":"progress", 0.18 -> 0.55 -> 0.80}</text>

      <!-- Step 6: Live ring update -->
      <line x1="278" y1="208" x2="94" y2="208" stroke="#2563EB" stroke-width="1.5" stroke-dasharray="5 3" marker-end="url(#seq-r)"/>
      <text x="186" y="202" text-anchor="middle" font-size="9.5" fill="#1D4ED8">Live radial progress ring update</text>

      <!-- Step 7: Final result -->
      <line x1="844" y1="234" x2="284" y2="234" stroke="#059669" stroke-width="1.9" marker-end="url(#seq-g)"/>
      <rect x="424" y="220" width="290" height="16" rx="3" fill="#FFFFFF"/>
      <text x="569" y="231" text-anchor="middle" font-size="9.3" font-family="SF Mono, Menlo, monospace" font-weight="700" fill="#047857">{"type":"result","ok":true,"sha256":"..."}</text>

      <!-- Step 8: Done -->
      <line x1="278" y1="252" x2="94" y2="252" stroke="#059669" stroke-width="1.9" marker-end="url(#seq-g)"/>
      <text x="186" y="247" text-anchor="middle" font-size="9.6" font-weight="700" fill="#047857">Atomic output + Completion toast</text>
    </svg>
    """


def build_html() -> str:
    total_pages = 9
    icon_hero = load_icon_svg(82)

    img_donut_light = img_data_uri("02-donut-toolbar-light.png")
    img_donut_dark = img_data_uri("03-donut-toolbar-dark.png")
    img_presets = img_data_uri("04-presets.png")
    img_shortcuts = img_data_uri("05-shortcuts-triggers.png")
    img_theme = img_data_uri("07-theme.png")
    img_about = img_data_uri("08-about.png")
    img_docx_proof = img_data_uri("09-conversion-output-proof.png")
    img_cli_proof = img_data_uri("10-cli-and-tests-proof.png")

    return f"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8" />
<title>Converio — End-to-End Project Demonstration Guide</title>
<style>
  @page {{
    size: A4 portrait;
    margin: 0;
  }}

  * {{
    box-sizing: border-box;
    margin: 0;
    padding: 0;
    -webkit-print-color-adjust: exact !important;
    print-color-adjust: exact !important;
  }}

  :root {{
    --ink: #0F172A;
    --body: #334155;
    --muted: #64748B;
    --line: #E2E8F0;
    --surface: #F8FAFC;
    --blue: #2563EB;
    --blue-soft: #EFF6FF;
    --indigo: #6D64D8;
    --indigo-soft: #F5F3FF;
    --emerald: #059669;
    --emerald-soft: #ECFDF5;
    --obsidian: #0B1120;
  }}

  body {{
    font-family: -apple-system, BlinkMacSystemFont, "SF Pro Display", "SF Pro Text", "Helvetica Neue", Arial, sans-serif;
    color: var(--ink);
    background: #FFFFFF;
    font-size: 9.4pt;
    line-height: 1.48;
    -webkit-font-smoothing: antialiased;
  }}

  code, pre {{
    font-family: "SF Mono", Menlo, Monaco, Consolas, monospace;
  }}

  /* Fixed A4 Editorial Sheets — Deterministic Zero-Overflow Pagination */
  .sheet {{
    width: 210mm;
    height: 297mm;
    position: relative;
    overflow: hidden;
    background: #FFFFFF;
    page-break-after: always;
    break-after: page;
    display: flex;
    flex-direction: column;
  }}
  .sheet:last-child {{
    page-break-after: auto;
    break-after: auto;
  }}

  /* ==================== COVER PAGE (PAGE 1) ==================== */
  .cover-sheet {{
    background: #FFFFFF;
    justify-content: space-between;
  }}

  .cover-top-band {{
    padding: 16mm 18mm 0 18mm;
    display: flex;
    justify-content: space-between;
    align-items: center;
  }}

  .cover-eyebrow {{
    display: inline-flex;
    align-items: center;
    gap: 8px;
    font-size: 8.5pt;
    font-weight: 600;
    color: var(--blue);
    letter-spacing: 0.04em;
  }}
  .cover-eyebrow .dot {{
    width: 7px;
    height: 7px;
    border-radius: 50%;
    background: var(--emerald);
  }}

  .cover-meta-pill {{
    font-size: 8.2pt;
    font-weight: 600;
    color: var(--body);
    background: var(--surface);
    border: 1px solid var(--line);
    padding: 4px 11px;
    border-radius: 999px;
  }}

  .cover-main {{
    padding: 12mm 18mm 8mm 18mm;
    flex: 1;
    display: flex;
    flex-direction: column;
    justify-content: center;
  }}

  .cover-logo-row {{
    display: flex;
    align-items: center;
    gap: 16px;
    margin-bottom: 18px;
  }}

  .cover-logo-badge {{
    width: 92px;
    height: 92px;
    border-radius: 22px;
    background: linear-gradient(145deg, #F8FAFC 0%, #EEF2FF 100%);
    border: 1px solid #E2E8F0;
    display: flex;
    align-items: center;
    justify-content: center;
    box-shadow: 0 10px 26px rgba(15, 23, 42, 0.08);
  }}

  .cover-wordmark {{
    font-size: 50pt;
    font-weight: 800;
    letter-spacing: -0.04em;
    line-height: 1.0;
    color: var(--ink);
  }}

  .cover-tagline {{
    font-size: 11.5pt;
    font-weight: 600;
    color: var(--indigo);
    margin-top: 5px;
    letter-spacing: -0.01em;
  }}

  .cover-rule {{
    width: 72px;
    height: 4px;
    border-radius: 2px;
    background: linear-gradient(90deg, var(--blue) 0%, var(--indigo) 60%, var(--emerald) 100%);
    margin: 18px 0 22px 0;
  }}

  .cover-title {{
    font-size: 24pt;
    font-weight: 700;
    line-height: 1.18;
    letter-spacing: -0.025em;
    color: var(--ink);
    max-width: 164mm;
    margin-bottom: 14px;
  }}

  .cover-lead {{
    font-size: 11pt;
    line-height: 1.62;
    color: var(--body);
    max-width: 158mm;
    margin-bottom: 28px;
  }}

  /* Cover architectural KPI row */
  .kpi-strip {{
    display: grid;
    grid-template-columns: repeat(4, 1fr);
    border-top: 1.5px solid var(--ink);
    border-bottom: 1px solid var(--line);
    padding: 16px 0;
    margin-bottom: 26px;
    gap: 14px;
  }}

  .kpi-item {{
    padding-right: 12px;
    border-right: 1px solid var(--line);
  }}
  .kpi-item:last-child {{
    border-right: none;
    padding-right: 0;
  }}

  .kpi-num {{
    font-size: 22pt;
    font-weight: 800;
    letter-spacing: -0.03em;
    line-height: 1.1;
    color: var(--ink);
  }}
  .kpi-num.accent-blue {{ color: var(--blue); }}
  .kpi-num.accent-indigo {{ color: var(--indigo); }}
  .kpi-num.accent-green {{ color: var(--emerald); }}

  .kpi-label {{
    font-size: 8.2pt;
    font-weight: 600;
    color: var(--muted);
    margin-top: 5px;
    line-height: 1.32;
  }}

  /* Cover Highlights 3-column strip */
  .cover-pillars {{
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: 14px;
  }}

  .pillar-card {{
    background: var(--surface);
    border: 1px solid var(--line);
    border-top: 2.5px solid var(--blue);
    border-radius: 8px;
    padding: 12px 13px;
  }}
  .pillar-card.indigo {{ border-top-color: var(--indigo); }}
  .pillar-card.emerald {{ border-top-color: var(--emerald); }}

  .pillar-title {{
    font-size: 9.4pt;
    font-weight: 700;
    color: var(--ink);
    margin-bottom: 4px;
  }}
  .pillar-desc {{
    font-size: 8.3pt;
    color: var(--body);
    line-height: 1.44;
  }}

  .cover-footer-band {{
    background: var(--obsidian);
    color: #E2E8F0;
    padding: 13mm 18mm;
    display: grid;
    grid-template-columns: 1.25fr 1.1fr 1.15fr;
    gap: 18px;
  }}

  .cf-label {{
    font-size: 7.4pt;
    font-weight: 700;
    text-transform: uppercase;
    letter-spacing: 0.08em;
    color: #94A3B8;
    margin-bottom: 4px;
  }}
  .cf-value {{
    font-size: 8.6pt;
    font-weight: 500;
    color: #F8FAFC;
    line-height: 1.42;
  }}
  .cf-value code {{
    color: #38BDF8;
    font-size: 8pt;
  }}

  /* ==================== RUNNING CHROME (PAGES 2–9) ==================== */
  .running-header {{
    padding: 11mm 16mm 4mm 16mm;
    display: flex;
    justify-content: space-between;
    align-items: center;
    border-bottom: 1px solid var(--line);
    flex-shrink: 0;
  }}
  .rh-left {{
    display: flex;
    align-items: center;
    gap: 7px;
    font-size: 8pt;
  }}
  .rh-dot {{
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: var(--blue);
  }}
  .rh-brand {{
    font-weight: 800;
    letter-spacing: 0.08em;
    color: var(--ink);
  }}
  .rh-sep {{
    color: #CBD5E1;
  }}
  .rh-doc {{
    color: var(--muted);
    font-weight: 500;
  }}
  .rh-right {{
    font-size: 8pt;
    font-weight: 600;
    color: var(--indigo);
  }}

  .page-body {{
    padding: 6.5mm 16mm 5mm 16mm;
    flex: 1;
    display: flex;
    flex-direction: column;
    overflow: hidden;
  }}

  .running-footer {{
    padding: 3.5mm 16mm 9.5mm 16mm;
    display: flex;
    justify-content: space-between;
    align-items: center;
    border-top: 1px solid var(--line);
    font-size: 7.6pt;
    color: var(--muted);
    flex-shrink: 0;
  }}
  .rf-right {{
    font-weight: 700;
    color: var(--ink);
    font-variant-numeric: tabular-nums;
  }}
  .rf-right span {{
    font-weight: 500;
    color: var(--muted);
  }}

  /* ==================== SECTION TYPOGRAPHY ==================== */
  .sec-head {{
    display: flex;
    align-items: baseline;
    gap: 10px;
    margin-bottom: 6px;
  }}
  .sec-num {{
    font-size: 10.5pt;
    font-weight: 800;
    color: var(--blue);
    font-variant-numeric: tabular-nums;
  }}
  h1.sec-title {{
    font-size: 16.5pt;
    font-weight: 800;
    letter-spacing: -0.025em;
    color: var(--ink);
    line-height: 1.15;
  }}
  .sec-lead {{
    font-size: 9.2pt;
    color: var(--body);
    line-height: 1.5;
    margin-bottom: 11px;
    max-width: 174mm;
  }}

  h2.sub-title {{
    font-size: 10.4pt;
    font-weight: 700;
    color: var(--ink);
    margin: 10px 0 6px 0;
    display: flex;
    align-items: center;
    gap: 7px;
  }}
  h2.sub-title::before {{
    content: "";
    width: 3.5px;
    height: 12px;
    border-radius: 2px;
    background: var(--indigo);
    display: inline-block;
  }}

  /* ==================== DIAGRAMS & TABLES ==================== */
  .diagram-card {{
    background: #FFFFFF;
    border: 1px solid var(--line);
    border-radius: 10px;
    padding: 8px 10px;
    margin-bottom: 10px;
    box-shadow: 0 2px 10px rgba(15, 23, 42, 0.03);
  }}
  .diagram-svg {{
    width: 100%;
    height: auto;
    display: block;
  }}

  table.editorial {{
    width: 100%;
    border-collapse: collapse;
    font-size: 8.15pt;
    line-height: 1.38;
  }}
  table.editorial thead th {{
    text-align: left;
    font-weight: 700;
    font-size: 7.7pt;
    text-transform: uppercase;
    letter-spacing: 0.05em;
    color: var(--muted);
    padding: 6px 8px;
    border-bottom: 1.5px solid var(--ink);
    background: var(--surface);
  }}
  table.editorial tbody td {{
    padding: 5.5px 8px;
    border-bottom: 1px solid var(--line);
    vertical-align: top;
    color: var(--body);
  }}
  table.editorial tbody tr:nth-child(even) {{
    background: #FAFCFF;
  }}
  table.editorial tbody td:first-child {{
    font-weight: 600;
    color: var(--ink);
  }}
  table.editorial code {{
    font-size: 7.5pt;
    background: #F1F5F9;
    color: #1E293B;
    padding: 1px 4px;
    border-radius: 3px;
  }}

  .badge {{
    display: inline-block;
    font-size: 7.3pt;
    font-weight: 700;
    padding: 2px 7px;
    border-radius: 999px;
    white-space: nowrap;
  }}
  .badge-pass {{
    background: var(--emerald-soft);
    color: #047857;
    border: 1px solid #A7F3D0;
  }}
  .badge-java {{
    background: var(--indigo-soft);
    color: #5B21B6;
    border: 1px solid #DDD6FE;
  }}
  .badge-net {{
    background: var(--blue-soft);
    color: #1D4ED8;
    border: 1px solid #BFDBFE;
  }}

  /* ==================== SCREENSHOT FRAMES ==================== */
  .shot-card {{
    background: #FFFFFF;
    border: 1px solid #CBD5E1;
    border-radius: 10px;
    overflow: hidden;
    box-shadow: 0 6px 18px rgba(15, 23, 42, 0.08);
    display: flex;
    flex-direction: column;
  }}
  .shot-card img {{
    width: 100%;
    height: auto;
    display: block;
    object-fit: contain;
  }}
  .shot-caption {{
    padding: 6px 10px;
    background: var(--surface);
    border-top: 1px solid var(--line);
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 8px;
  }}
  .shot-caption strong {{
    font-size: 8.3pt;
    color: var(--ink);
  }}
  .shot-caption span {{
    font-size: 7.8pt;
    color: var(--muted);
  }}

  table.editorial.compact {{
    font-size: 7.75pt;
    line-height: 1.32;
  }}
  table.editorial.compact thead th {{
    padding: 4.5px 7px;
  }}
  table.editorial.compact tbody td {{
    padding: 3.8px 7px;
  }}

  /* Page 3 dual vertical showcase */
  .showcase-stack {{
    display: flex;
    flex-direction: column;
    gap: 10px;
    flex: 1;
    justify-content: flex-start;
  }}
  .showcase-stack .shot-card img {{
    height: 95mm;
    width: 100%;
    object-fit: cover;
    object-position: top left;
  }}

  /* Page 4 2x2 Gallery */
  .gallery-grid {{
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 11px;
    margin-bottom: 10px;
  }}
  .gallery-grid .shot-card img {{
    height: 67mm;
    width: 100%;
    object-fit: cover;
    object-position: top left;
  }}
  .gallery-cap {{
    padding: 7px 9px;
    background: var(--surface);
    border-top: 1px solid var(--line);
  }}
  .gallery-cap .gc-title {{
    font-size: 8.5pt;
    font-weight: 700;
    color: var(--ink);
    margin-bottom: 2px;
  }}
  .gallery-cap .gc-desc {{
    font-size: 7.6pt;
    color: var(--body);
    line-height: 1.38;
  }}

  .engines-strip {{
    background: var(--obsidian);
    color: #F8FAFC;
    border-radius: 9px;
    padding: 10px 13px;
    margin-top: auto;
  }}
  .engines-strip-title {{
    font-size: 8.2pt;
    font-weight: 700;
    color: #38BDF8;
    text-transform: uppercase;
    letter-spacing: 0.06em;
    margin-bottom: 5px;
  }}
  .engine-pills {{
    display: flex;
    flex-wrap: wrap;
    gap: 6px;
  }}
  .epill {{
    font-size: 7.7pt;
    font-weight: 600;
    background: #1E293B;
    color: #E2E8F0;
    border: 1px solid #334155;
    padding: 3px 8px;
    border-radius: 5px;
  }}
  .epill.java {{
    background: #312E81;
    border-color: #6366F1;
    color: #EEF2FF;
  }}

  /* ==================== QUALITY GRID (PAGE 6) ==================== */
  .quality-grid {{
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 9px;
    margin-bottom: 10px;
  }}
  .q-box {{
    background: var(--surface);
    border: 1px solid var(--line);
    border-left: 3.5px solid var(--blue);
    border-radius: 7px;
    padding: 9px 11px;
  }}
  .q-box.indigo {{ border-left-color: var(--indigo); }}
  .q-box.emerald {{ border-left-color: var(--emerald); }}
  .q-box.navy {{ border-left-color: var(--ink); }}

  .q-title {{
    font-size: 8.9pt;
    font-weight: 700;
    color: var(--ink);
    margin-bottom: 4px;
  }}
  .q-list {{
    padding-left: 14px;
    font-size: 7.9pt;
    color: var(--body);
    line-height: 1.42;
  }}
  .q-list li {{
    margin-bottom: 2.5px;
  }}
  .q-list strong {{ color: var(--ink); }}

  /* ==================== RUNBOOK (PAGE 8) ==================== */
  .step-block {{
    display: grid;
    grid-template-columns: 62px 1fr;
    gap: 10px;
    margin-bottom: 9px;
    align-items: start;
  }}
  .step-time {{
    background: var(--blue-soft);
    border: 1px solid #BFDBFE;
    color: #1D4ED8;
    border-radius: 7px;
    padding: 6px 4px;
    text-align: center;
  }}
  .step-time .st-num {{
    font-size: 8.8pt;
    font-weight: 800;
    display: block;
  }}
  .step-time .st-min {{
    font-size: 7.1pt;
    font-weight: 600;
    color: #3B82F6;
  }}
  .step-content {{
    background: #FFFFFF;
    border: 1px solid var(--line);
    border-radius: 8px;
    padding: 9px 11px;
    min-width: 0;
  }}
  .step-title {{
    font-size: 9.4pt;
    font-weight: 700;
    color: var(--ink);
    margin-bottom: 4px;
  }}
  .step-text {{
    font-size: 8.2pt;
    color: var(--body);
    line-height: 1.44;
  }}
  .step-text ul {{
    padding-left: 15px;
    margin-top: 3px;
  }}
  .step-text li {{
    margin-bottom: 2.5px;
  }}

  pre.cmd-block {{
    background: var(--obsidian);
    color: #E2E8F0;
    border-radius: 7px;
    padding: 8px 11px;
    font-size: 7.3pt;
    line-height: 1.46;
    margin-top: 6px;
    overflow: hidden;
    white-space: pre-wrap;
    word-break: normal;
    overflow-wrap: break-word;
    border: 1px solid #1E293B;
  }}
  pre.cmd-block .c-cmt {{ color: #64748B; }}
  pre.cmd-block .c-cmd {{ color: #38BDF8; font-weight: 600; }}
  pre.cmd-block .c-str {{ color: #34D399; }}

  .file-grid {{
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 6px;
    margin-top: 5px;
  }}
  .file-chip {{
    background: var(--surface);
    border: 1px solid var(--line);
    border-radius: 5px;
    padding: 5px 8px;
    font-size: 7.3pt;
    min-width: 0;
    overflow: hidden;
  }}
  .file-chip code {{
    display: block;
    color: var(--indigo);
    font-weight: 700;
    font-size: 7.1pt;
    margin-bottom: 1px;
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
  }}
  .file-chip span {{
    color: var(--body);
  }}

  /* ==================== VIVA Q&A (PAGE 9) ==================== */
  .qa-list {{
    display: flex;
    flex-direction: column;
    gap: 8px;
    margin-bottom: 12px;
  }}
  .qa-card {{
    background: #FFFFFF;
    border: 1px solid var(--line);
    border-left: 3.5px solid var(--indigo);
    border-radius: 7px;
    padding: 8px 11px;
  }}
  .qa-q {{
    font-size: 8.8pt;
    font-weight: 700;
    color: var(--ink);
    margin-bottom: 3px;
  }}
  .qa-a {{
    font-size: 8.1pt;
    color: var(--body);
    line-height: 1.44;
  }}

  .docs-grid {{
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: 7px;
    margin-bottom: 11px;
  }}
  .doc-pill {{
    background: var(--surface);
    border: 1px solid var(--line);
    border-radius: 6px;
    padding: 6px 8px;
  }}
  .doc-pill code {{
    display: block;
    font-size: 7.3pt;
    font-weight: 700;
    color: var(--blue);
    margin-bottom: 2px;
  }}
  .doc-pill span {{
    font-size: 7.4pt;
    color: var(--muted);
  }}

  .attribution-box {{
    background: var(--obsidian);
    color: #CBD5E1;
    border-radius: 9px;
    padding: 11px 14px;
    margin-top: auto;
    display: flex;
    justify-content: space-between;
    align-items: center;
    gap: 14px;
  }}
  .attr-title {{
    font-size: 8.5pt;
    font-weight: 700;
    color: #FFFFFF;
    margin-bottom: 3px;
  }}
  .attr-text {{
    font-size: 7.7pt;
    line-height: 1.44;
    color: #CBD5E1;
  }}
  .attr-badge {{
    flex-shrink: 0;
    background: #1E293B;
    border: 1px solid #334155;
    color: #34D399;
    font-size: 7.8pt;
    font-weight: 700;
    padding: 7px 11px;
    border-radius: 7px;
    text-align: center;
  }}

  /* Two-column concise summary row on Page 2 */
  .two-col {{
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 12px;
    margin-bottom: 9px;
  }}
  .info-card {{
    background: var(--surface);
    border: 1px solid var(--line);
    border-radius: 8px;
    padding: 9px 11px;
  }}
  .info-card-title {{
    font-size: 8.7pt;
    font-weight: 700;
    color: var(--ink);
    margin-bottom: 3px;
  }}
  .info-card p {{
    font-size: 8.05pt;
    color: var(--body);
    line-height: 1.44;
  }}
</style>
</head>
<body>

<!-- ==================== PAGE 1: FULL-BLEED EDITORIAL COVER ==================== -->
<section class="sheet cover-sheet">
  <div class="cover-top-band">
    <div class="cover-eyebrow">
      <span class="dot"></span>
      <span>PROJECT DEMONSTRATION &amp; TECHNICAL DOSSIER</span>
    </div>
    <div class="cover-meta-pill">v2.7.0 &middot; Branch <code>converio-java</code> &middot; macOS arm64</div>
  </div>

  <div class="cover-main">
    <div class="cover-logo-row">
      <div class="cover-logo-badge">{icon_hero}</div>
      <div>
        <div class="cover-wordmark">Converio</div>
        <div class="cover-tagline">Drag, drop, converted &mdash; 100% offline.</div>
      </div>
    </div>

    <div class="cover-rule"></div>

    <div class="cover-title">Privacy-First Offline Desktop File Conversion Suite<br/>in a Hybrid Java 21 LTS + .NET 10 Architecture</div>

    <p class="cover-lead">
      Converio combines a native cross-platform Avalonia UI desktop experience and radial cursor-following Donut toolbar with
      original, production-integrated <strong>Java 21 LTS</strong> multi-hop route planning, studio-grade raster image DSP,
      and structured-data conversion engines communicating over a zero-network NDJSON stdin/stdout protocol.
    </p>

    <div class="kpi-strip">
      <div class="kpi-item">
        <div class="kpi-num accent-green">3,100+</div>
        <div class="kpi-label">Automated Unit &amp; Integration Tests Passing (0 Failures)</div>
      </div>
      <div class="kpi-item">
        <div class="kpi-num accent-indigo">795 / 795</div>
        <div class="kpi-label">Java 21 &harr; C# Multi-Hop Route Parity Queries Verified</div>
      </div>
      <div class="kpi-item">
        <div class="kpi-num accent-blue">19 / 19</div>
        <div class="kpi-label">End-to-End Multi-Format Studio Quality Benchmark</div>
      </div>
      <div class="kpi-item">
        <div class="kpi-num">47 MB</div>
        <div class="kpi-label">Bundled <code>jlink</code> Java 21 Runtime (Zero Host JDK Needed)</div>
      </div>
    </div>

    <div class="cover-pillars">
      <div class="pillar-card">
        <div class="pillar-title">Zero-Network Privacy</div>
        <div class="pillar-desc">No cloud uploads, no telemetry, and no localhost HTTP ports. Strictly verified via IL static audit (<code>CleanNoNetworkTests</code>) and anonymous OS pipe IPC.</div>
      </div>
      <div class="pillar-card indigo">
        <div class="pillar-title">Genuine Java 21 Core</div>
        <div class="pillar-desc">Original <code>converio-planner</code> (Dijkstra) and <code>converio-engine</code> (Lanczos-3, Median-Cut GIF, DOM XML, OOP/DSA/Concurrency) run live inside the app.</div>
      </div>
      <div class="pillar-card emerald">
        <div class="pillar-title">Self-Contained macOS App</div>
        <div class="pillar-desc">Installed cleanly at <code>/Applications/Converio.app</code> with native Finder gestures, Accessibility hook, and bundled runtime verified under empty host <code>PATH</code>.</div>
      </div>
    </div>
  </div>

  <div class="cover-footer-band">
    <div>
      <div class="cf-label">Workspace &amp; Installed Artifact</div>
      <div class="cf-value">Repo: <code>/Users/rahulursnr/Converio</code><br/>App: <code>/Applications/Converio.app</code></div>
    </div>
    <div>
      <div class="cf-label">Technology Stack</div>
      <div class="cf-value">Java 21 LTS (Maven, JUnit 5, Jackson)<br/>.NET 10 (C#, Avalonia UI, xUnit)</div>
    </div>
    <div>
      <div class="cf-label">License &amp; Upstream Attribution</div>
      <div class="cf-value">MIT License &mdash; Derived from <code>KnifeLemon/Filee</code> with full commit history &amp; third-party notices preserved.</div>
    </div>
  </div>
</section>

<!-- ==================== PAGE 2: EXECUTIVE ARCHITECTURE & STRUCTURE ==================== -->
<section class="sheet">
  {page_header("01", "System Architecture & Project Layout")}
  <div class="page-body">
    <div class="sec-head">
      <span class="sec-num">01</span>
      <h1 class="sec-title">Hybrid Polyglot Architecture &amp; Normalized Structure</h1>
    </div>
    <p class="sec-lead">
      Rather than discarding 40+ mature format backends and native OS shell integrations in a risky full rewrite, Converio establishes
      clean, high-impact <strong>Java 21 migration boundaries</strong> integrated into the .NET 10 control plane over versioned NDJSON stdio pipes.
    </p>

    <div class="two-col">
      <div class="info-card">
        <div class="info-card-title">Why This Migration Boundary Works</div>
        <p>Graph shortest-path route planning (<code>converio-planner</code>) and raster image + structured-data codecs (<code>converio-engine</code>) are self-contained, compute-intensive domains where Java 21 OOP, DSA, concurrency, and signal processing shine while preserving 100% UI and native codec parity.</p>
      </div>
      <div class="info-card">
        <div class="info-card-title">Zero-Network Security &amp; Fallback Guarantee</div>
        <p>Every Java invocation runs as a local subprocess over anonymous stdin/stdout pipes with cooperative cancellation, bounded backpressure, SHA-256 verification, and transparent fallback to LibreOffice, PDFium, ImageMagick, FFmpeg, Pandoc, and Ghostscript for specialized formats.</p>
      </div>
    </div>

    <h2 class="sub-title">Polyglot Runtime &amp; IPC Topology</h2>
    <div class="diagram-card" style="padding: 6px 8px; margin-bottom: 7px;">
      {architecture_svg()}
    </div>

    <h2 class="sub-title" style="margin: 6px 0 5px 0;">Clean Normalized Repository Structure (Converio.slnx + java/pom.xml)</h2>
    <table class="editorial compact">
      <thead>
        <tr>
          <th style="width: 28%;">Module / Path</th>
          <th style="width: 17%;">Runtime</th>
          <th>Primary Engineering Responsibility</th>
        </tr>
      </thead>
      <tbody>
        <tr>
          <td><code>Converio.slnx</code></td>
          <td><span class="badge badge-net">.NET 10</span></td>
          <td>Unified solution file referencing all rebranded <code>Converio.*</code> projects and xUnit test suites.</td>
        </tr>
        <tr>
          <td><code>src/Converio.App</code></td>
          <td><span class="badge badge-net">Avalonia / C#</span></td>
          <td>Desktop GUI, cursor-following Radial Donut toolbar, menu-bar tray, settings, light/dark &amp; Material You themes.</td>
        </tr>
        <tr>
          <td><code>src/Converio.Cli</code></td>
          <td><span class="badge badge-net">.NET 10 / C#</span></td>
          <td>Offline command-line executable (<code>converio-cli</code>, symlinked to <code>~/.local/bin/converio</code>) with batch &amp; engine probes.</td>
        </tr>
        <tr>
          <td><code>src/Converio.Core</code></td>
          <td><span class="badge badge-net">.NET 10 / C#</span></td>
          <td>Format catalog, <code>JobQueue</code>, presets, output allocation, and <code>IRoutePlanBackend</code> / <code>JavaRoutePlanBackend</code>.</td>
        </tr>
        <tr>
          <td><code>src/Converio.Engines</code></td>
          <td><span class="badge badge-net">.NET 10 / C#</span></td>
          <td><code>EngineRegistry</code>, <code>JavaEngineConverter</code> IPC bridge, LibreOffice lossless profile, PDFium, ImageMagick, FFmpeg, Pandoc.</td>
        </tr>
        <tr>
          <td><code>src/Converio.Platform.*</code></td>
          <td><span class="badge badge-net">.NET 10 / C#</span></td>
          <td>macOS/Linux/Windows integrations: Accessibility input hook, Finder Services, LaunchAgent, Trash &amp; windowing.</td>
        </tr>
        <tr>
          <td><code>java/converio-planner</code></td>
          <td><span class="badge badge-java">Java 21 LTS</span></td>
          <td>Original Maven module implementing multi-hop Dijkstra shortest-path route planning (<code>converio-planner.jar</code>).</td>
        </tr>
        <tr>
          <td><code>java/converio-engine</code></td>
          <td><span class="badge badge-java">Java 21 LTS</span></td>
          <td>Original OOP/DSA/Concurrency conversion engine: Lanczos-3, EXIF, Median-Cut GIF, LZW TIFF, DOM XML, CSV/YAML/JSON.</td>
        </tr>
        <tr>
          <td><code>tests/Converio.*.Tests</code></td>
          <td><span class="badge badge-pass">xUnit + JUnit 5</span></td>
          <td>3,100+ automated tests covering routing parity, zero-network IL audit, IPC concurrency, studio fidelity, and UI rendering.</td>
        </tr>
        <tr>
          <td><code>build/package-macos-converio.sh</code></td>
          <td><span class="badge badge-pass">Bash + jlink</span></td>
          <td>Builds, bundles <code>47 MB</code> Java 21 runtime, signs, installs, and smoke-tests standalone <code>/Applications/Converio.app</code>.</td>
        </tr>
      </tbody>
    </table>
  </div>
  {page_footer(2, total_pages)}
</section>

<!-- ==================== PAGE 3: UI SHOWCASE I (RADIAL DONUT LIGHT & DARK) ==================== -->
<section class="sheet">
  {page_header("02", "Application UI Showcase — Radial Donut")}
  <div class="page-body">
    <div class="sec-head">
      <span class="sec-num">02</span>
      <h1 class="sec-title">Signature Radial &ldquo;Donut&rdquo; Toolbar (Light &amp; Dark Modes)</h1>
    </div>
    <p class="sec-lead">
      Holding <strong><code>&#8997; Option</code> while dragging files in Finder</strong> (or pressing <code>&#8963;&#8997; Space</code>) opens
      Converio&rsquo;s radial Donut directly under the cursor. Profiles adapt automatically to the selected file type, support dual
      front/back faces (flipped via <code>Tab</code> or scroll wheel), and render in both crisp Light and Dark themes.
    </p>

    <div class="showcase-stack">
      <div class="shot-card">
        <img src="{img_donut_light}" alt="Converio Radial Donut Toolbar — Light Theme" />
        <div class="shot-caption">
          <strong>Fig 2.1 &mdash; Donut Customizer (Light &middot; Converio Soft)</strong>
          <span>17 profiles &middot; Dual Front (7) / Back (8) faces &middot; Drag-to-reorder</span>
        </div>
      </div>

      <div class="shot-card">
        <img src="{img_donut_dark}" alt="Converio Radial Donut Toolbar — Dark Theme" />
        <div class="shot-caption">
          <strong>Fig 2.2 &mdash; Donut Customizer (Dark Emerald Theme)</strong>
          <span>Zero-glare dark workspace &middot; Custom accents &middot; Mixed-selection rules</span>
        </div>
      </div>
    </div>
  </div>
  {page_footer(3, total_pages)}
</section>

<!-- ==================== PAGE 4: UI SHOWCASE II (2x2 GALLERY + ENGINE STACK) ==================== -->
<section class="sheet">
  {page_header("02", "Application UI Showcase — Controls, Themes & Governance")}
  <div class="page-body">
    <div class="sec-head">
      <span class="sec-num">02</span>
      <h1 class="sec-title">Presets, macOS Triggers, Theme Studio &amp; Licensing</h1>
    </div>
    <p class="sec-lead">
      Every workflow parameter&mdash;from 300 DPI print scaling and EXIF/ICC preservation to native macOS Finder gestures, dynamic
      Material You theming, and transparent MIT attribution&mdash;is configurable offline inside the Converio desktop shell.
    </p>

    <div class="gallery-grid">
      <div class="shot-card">
        <img src="{img_presets}" alt="Converio Presets Library" />
        <div class="gallery-cap">
          <div class="gc-title">Fig 2.3 &mdash; Conversion Presets Library</div>
          <div class="gc-desc">Fine-grained format targets: resize, rotation, 300 DPI default, scan cleanup, transparency background, EXIF &amp; ICC retention.</div>
        </div>
      </div>

      <div class="shot-card">
        <img src="{img_shortcuts}" alt="Converio macOS Gesture Triggers" />
        <div class="gallery-cap">
          <div class="gc-title">Fig 2.4 &mdash; Native macOS Gesture Triggers</div>
          <div class="gc-desc">Configurable Finder &amp; Desktop hooks (<code>&#8997; Option + Left Drag</code>, <code>&#8963; + &#8997; + Space</code>) backed by macOS Accessibility API.</div>
        </div>
      </div>

      <div class="shot-card">
        <img src="{img_theme}" alt="Converio Theme Customization" />
        <div class="gallery-cap">
          <div class="gc-title">Fig 2.5 &mdash; Theme Studio &amp; Live Donut Preview</div>
          <div class="gc-desc">Switch seamlessly between <em>Converio Soft</em> and <em>Material You (M3)</em>, System/Light/Dark modes, and custom hex accents (<code>#7F77DD</code>).</div>
        </div>
      </div>

      <div class="shot-card">
        <img src="{img_about}" alt="Converio About and Third-Party Notices" />
        <div class="gallery-cap">
          <div class="gc-title">Fig 2.6 &mdash; About, Safe Updates &amp; Third-Party Notices</div>
          <div class="gc-desc">Converio v2.7.0 identity, disabled upstream auto-updater (cannot overwrite Converio), and complete MIT + component notices.</div>
        </div>
      </div>
    </div>

    <div class="engines-strip">
      <div class="engines-strip-title">Verified Offline Multi-Engine Stack Inside /Applications/Converio.app</div>
      <div class="engine-pills">
        <span class="epill java">Java 21 Route Planner (Dijkstra)</span>
        <span class="epill java">Java 21 Image &amp; Data Engine (ImageIO + Jackson)</span>
        <span class="epill">LibreOffice 26.8 (Lossless Office &rarr; PDF)</span>
        <span class="epill">PDFium (300 DPI PDF Rendering)</span>
        <span class="epill">ImageMagick (RAW / HEIC / AVIF / 4:4:4)</span>
        <span class="epill">FFmpeg 9.0 (Audio &amp; Video)</span>
        <span class="epill">Pandoc 3.14 (Markdown / LaTeX / DOCX)</span>
        <span class="epill">Ghostscript 10.8 (EPS / PostScript)</span>
        <span class="epill">Tesseract (Offline OCR)</span>
      </div>
    </div>
  </div>
  {page_footer(4, total_pages)}
</section>

<!-- ==================== PAGE 5: JAVA 21 ACADEMIC CONTRIBUTIONS + IPC SEQUENCE ==================== -->
<section class="sheet">
  {page_header("03", "Original Java 21 Academic Contributions")}
  <div class="page-body">
    <div class="sec-head">
      <span class="sec-num">03</span>
      <h1 class="sec-title">Java 21 OOP, DSA, Design Patterns &amp; Concurrency</h1>
    </div>
    <p class="sec-lead">
      Every Java 21 component below is <strong>actively invoked in production</strong> by <code>/Applications/Converio.app</code> and
      <code>converio-cli</code>&mdash;zero dead code, zero disconnected academic stubs.
    </p>

    <table class="editorial" style="margin-bottom: 10px;">
      <thead>
        <tr>
          <th style="width: 24%;">CS / Java Concept</th>
          <th style="width: 29%;">Implementation Class</th>
          <th>Real Production Responsibility</th>
        </tr>
      </thead>
      <tbody>
        <tr>
          <td>Abstraction &amp; Template Method</td>
          <td><code>FormatConverter&lt;O&gt;</code>,<br/><code>AbstractFormatConverter&lt;O&gt;</code></td>
          <td>Enforces uniform conversion lifecycle: input validation &rarr; temp staging &rarr; <code>doConvert()</code> &rarr; SHA-256 digest &rarr; atomic rename.</td>
        </tr>
        <tr>
          <td>Java 21 Sealed Hierarchy &amp; Records</td>
          <td><code>ConversionOptions</code> (<code>sealed</code>),<br/><code>ImageOptions</code>, <code>DataOptions</code></td>
          <td>Exhaustive pattern-matched immutable option records with constructor invariant validation and strongly typed <code>FormatId</code>.</td>
        </tr>
        <tr>
          <td>Strategy Design Pattern</td>
          <td><code>ImageTransformStrategy</code>,<br/><code>StructuredDataCodec</code></td>
          <td>Pluggable image pipeline (EXIF Orientation, Lanczos-3 Resize, ColorSpace) &amp; polymorphic 4&times;4 structured-data matrix.</td>
        </tr>
        <tr>
          <td>Factory Design Pattern</td>
          <td><code>ConverterFactory</code>, <code>CodecFactory</code>,<br/><code>ConversionOptionsFactory</code></td>
          <td>Decouples converter instantiation, codec discovery, and JSON wire option materialization from the protocol server.</td>
        </tr>
        <tr>
          <td>HashMap / HashSet + RWLock</td>
          <td><code>ConverterRegistry</code></td>
          <td><code>HashMap&lt;ConversionEdge, FormatConverter&lt;?&gt;&gt;</code> (O(1) dispatch) + adjacency <code>HashMap&lt;FormatId, Set&lt;FormatId&gt;&gt;</code> under <code>ReentrantReadWriteLock</code>.</td>
        </tr>
        <tr>
          <td>Graph Algorithm (Dijkstra)</td>
          <td><code>RoutePlannerEngine</code><br/>(<code>converio-planner</code>)</td>
          <td>Weighted directed multi-hop shortest-path route solver with binary-heap <code>PriorityQueue</code>; 795/795 C# parity verified.</td>
        </tr>
        <tr>
          <td>Recursive Tree DFS</td>
          <td><code>StructuredDataTreeProcessor</code></td>
          <td>Recursive DFS depth guard, live tree telemetry (<code>nodeCount</code>, <code>leafCount</code>, <code>maxDepth</code>), and dot-notation flattening to CSV.</td>
        </tr>
        <tr>
          <td>Bounded Queue &amp; Concurrency</td>
          <td><code>BoundedConversionExecutor</code>,<br/><code>StdioEngineServer</code></td>
          <td><code>ArrayBlockingQueue</code> backpressure, <code>Semaphore</code> concurrency gate, <code>ConcurrentHashMap</code> cancel registry, <code>ReentrantLock</code> stdout framing.</td>
        </tr>
        <tr>
          <td>Signal Processing &amp; Quantization</td>
          <td><code>ResizeTransformStrategy</code>,<br/><code>GifQuantizer</code>, <code>ExifOrientationReader</code></td>
          <td>Two-pass separable <strong>Lanczos-3</strong> sinc resampling, <strong>Median-Cut + Floyd-Steinberg</strong> GIF quantizer, binary JPEG/TIFF EXIF parser.</td>
        </tr>
      </tbody>
    </table>

    <h2 class="sub-title">Zero-Network NDJSON Stdio IPC Lifecycle</h2>
    <div class="diagram-card" style="margin-bottom: 0;">
      {sequence_svg()}
    </div>
  </div>
  {page_footer(5, total_pages)}
</section>

<!-- ==================== PAGE 6: STUDIO-GRADE QUALITY ENGINEERING & OUTPUT PROOF ==================== -->
<section class="sheet">
  {page_header("04", "Studio-Grade Conversion Quality Engineering")}
  <div class="page-body">
    <div class="sec-head">
      <span class="sec-num">04</span>
      <h1 class="sec-title">Format-Specific Fidelity &amp; Live Conversion Proof</h1>
    </div>
    <p class="sec-lead">
      Every major format family was audited and upgraded from baseline defaults to studio-grade accuracy, backed by automated
      regression assertions in <code>ConversionFidelityTest.java</code> and real-document verification.
    </p>

    <div class="quality-grid">
      <div class="q-box">
        <div class="q-title">1. Office &amp; Text &rarr; Lossless PDF</div>
        <ul class="q-list">
          <li><strong>LibreOffice Routing:</strong> Enabled for Documents, Sheets, Slides &amp; direct <code>TXT &rarr; PDF</code> via Writer.</li>
          <li><strong>Lossless Profile:</strong> <code>UseLosslessCompression=true</code>, <code>ReduceImageResolution=false</code>, <code>Quality=100</code>, Tagged PDF &amp; embedded fonts.</li>
          <li><strong>Font Substitutions:</strong> Metric-compatible mappings (<code>Aptos/Calibri &rarr; Carlito</code>, <code>Cambria &rarr; Caladea</code>, <code>Consolas &rarr; Liberation Mono</code>).</li>
        </ul>
      </div>

      <div class="q-box indigo">
        <div class="q-title">2. Java 21 Raster Image Pipeline</div>
        <ul class="q-list">
          <li><strong>EXIF Auto-Orientation:</strong> Parses binary JPEG APP1 / TIFF IFD0 tags (<code>1..8</code>) so phone photos never rotate sideways.</li>
          <li><strong>Separable Lanczos-3:</strong> Premultiplied-alpha sinc resampling eliminates moir&eacute; and dark transparent halos.</li>
          <li><strong>4:4:4 JPEG &amp; LZW TIFF:</strong> Full chroma at <code>Q &ge; 90</code>, Rec. 709 Gray+Alpha PNG (Type 4), <strong>92.6&times;</strong> LZW TIFF compression &amp; Median-Cut GIF.</li>
        </ul>
      </div>

      <div class="q-box emerald">
        <div class="q-title">3. PDF &rarr; Print-Grade Images &amp; DOCX</div>
        <ul class="q-list">
          <li><strong>300 DPI Default:</strong> Upgraded <code>PdfOptions.RenderDpi</code> from 150 to <strong>300 DPI</strong> (<code>2480 &times; 3507</code> px crisp A4 output).</li>
          <li><strong>Clean PDF &rarr; DOCX:</strong> Reconstructs editable Word structure faithfully (<code>1.93 MB</code> verified output).</li>
          <li><strong>4:4:4 ImageMagick Parity:</strong> Matches Java 21 chroma quality for WebP, HEIC, AVIF &amp; RAW assets.</li>
        </ul>
      </div>

      <div class="q-box navy">
        <div class="q-title">4. Java 21 Structured Data Matrix</div>
        <ul class="q-list">
          <li><strong>XXE-Hardened DOM XML:</strong> Emits UTF-8 prolog, preserves root names, <code>@attr</code>/<code>#text</code>, repeated siblings &amp; reversible <code>_xHHHH_</code> QNames.</li>
          <li><strong>Typed CSV &amp; Multi-Doc YAML:</strong> Strips UTF-8 BOMs, auto-sniffs delimiters, preserves leading-zero codes (<code>"00701"</code>) &amp; <code>BigDecimal</code> precision.</li>
          <li><strong>RFC 4180 Minimal Quoting:</strong> Clean round-trips across all 12 directed edges of <code>JSON &harr; YAML &harr; XML &harr; CSV</code>.</li>
        </ul>
      </div>
    </div>

    <div class="shot-card" style="flex: 1;">
      <img src="{img_docx_proof}" alt="Live DOCX to Lossless PDF Output Proof" style="flex: 1; object-fit: contain; background: #F8FAFC; max-height: 118mm;" />
      <div class="shot-caption">
        <strong>Fig 4.1 &mdash; Real-World Output Proof: DS-problem_solving.docx &rarr; Lossless PDF (23 / 23 Pages Exact Match, 2.48 MB)</strong>
        <span>Full-resolution embedded screenshots &middot; Exact code indentation &amp; typography</span>
      </div>
    </div>
  </div>
  {page_footer(6, total_pages)}
</section>

<!-- ==================== PAGE 7: VERIFICATION MATRIX & BENCHMARK PROOF ==================== -->
<section class="sheet">
  {page_header("05", "Verification Matrix & Live Benchmark Proof")}
  <div class="page-body">
    <div class="sec-head">
      <span class="sec-num">05</span>
      <h1 class="sec-title">End-to-End Automated Test Suite &amp; 19-Format Benchmark</h1>
    </div>
    <p class="sec-lead">
      Every layer of the hybrid stack&mdash;Java 21 Maven modules, .NET 10 libraries, macOS platform bindings, zero-network security
      guarantees, standalone bundle execution, and live multi-format output accuracy&mdash;passes 100% with zero warnings and zero errors.
    </p>

    <table class="editorial" style="margin-bottom: 12px;">
      <thead>
        <tr>
          <th style="width: 26%;">Verification Suite</th>
          <th style="width: 48%;">Validated Scope</th>
          <th style="width: 26%;">Measured Result</th>
        </tr>
      </thead>
      <tbody>
        <tr>
          <td>Java 21 Maven Reactor</td>
          <td><code>converio-planner</code> + <code>converio-engine</code> (OOP, DSA, Concurrency, Lanczos-3, Fidelity)</td>
          <td><span class="badge badge-pass">100% PASSED</span> &nbsp;0 failures</td>
        </tr>
        <tr>
          <td>.NET 10 Build &amp; Style</td>
          <td><code>Converio.slnx</code> (<code>Release</code>) + <code>dotnet format --verify-no-changes</code></td>
          <td><span class="badge badge-pass">0 WARNINGS</span> &nbsp;0 errors</td>
        </tr>
        <tr>
          <td><code>Converio.Core.Tests</code></td>
          <td>Route planning, presets, output allocation, differential Java planner parity</td>
          <td><span class="badge badge-pass">2,519 PASSED</span> &nbsp;0 failed</td>
        </tr>
        <tr>
          <td><code>Converio.Platform.Tests</code></td>
          <td>macOS Services, LaunchAgent, <code>Info.plist</code>, config paths, Trash &amp; Accessibility</td>
          <td><span class="badge badge-pass">136 PASSED</span> &nbsp;0 failed</td>
        </tr>
        <tr>
          <td><code>Converio.Engines.Tests</code></td>
          <td>Zero-network IL audit, 795-query live route parity, Java IPC, LibreOffice profile</td>
          <td><span class="badge badge-pass">173 PASSED</span> &nbsp;0 failed</td>
        </tr>
        <tr>
          <td><code>Converio.Cli.Tests</code></td>
          <td>Full CLI command matrix executed under <code>CONVERIO_JAVA_PLANNER=strict</code></td>
          <td><span class="badge badge-pass">203 PASSED</span> &nbsp;0 failed</td>
        </tr>
        <tr>
          <td><code>Converio.App.Tests</code></td>
          <td>Rebrand checks, disabled upstream updater, i18n, diagnostics, UI <code>RenderTests</code></td>
          <td><span class="badge badge-pass">220+ PASSED</span> &nbsp;0 failed</td>
        </tr>
        <tr>
          <td>Standalone Bundle Audit</td>
          <td><code>/Applications/Converio.app</code> executed under <code>env -i PATH=/usr/bin:/bin</code></td>
          <td><span class="badge badge-pass">PASS</span> &nbsp;Bundled jlink JDK 21</td>
        </tr>
        <tr>
          <td>19-Format Live E2E Suite</td>
          <td><code>DOCX&harr;PDF</code>, <code>TXT&rarr;PDF</code>, <code>PDF&rarr;PNG</code> (300 DPI), <code>CSV&rarr;XLSX&rarr;PDF</code>, <code>MD</code>, 6 Images, 4 Data, Audio</td>
          <td><span class="badge badge-pass">19 / 19 PASS</span> &nbsp;Studio fidelity</td>
        </tr>
      </tbody>
    </table>

    <div class="shot-card" style="flex: 1; background: #0B1120; border-color: #1E293B;">
      <img src="{img_cli_proof}" alt="Converio CLI and End-to-End Verification Output" style="width: 100%; height: auto; max-height: 112mm; object-fit: contain; background: #0B1120;" />
      <div class="shot-caption" style="background: #0F172A; border-top-color: #1E293B;">
        <strong style="color: #F8FAFC; font-size: 8pt;">Fig 5.1 &mdash; Live Standalone CLI &amp; End-to-End Benchmark Proof</strong>
        <span style="color: #94A3B8; font-size: 7.6pt;">Verified on macOS arm64 &middot; Zero host Java dependency</span>
      </div>
    </div>
  </div>
  {page_footer(7, total_pages)}
</section>

<!-- ==================== PAGE 8: 5-MINUTE LIVE DEMONSTRATION RUNBOOK ==================== -->
<section class="sheet">
  {page_header("06", "5-Minute Live Demonstration Runbook")}
  <div class="page-body">
    <div class="sec-head">
      <span class="sec-num">06</span>
      <h1 class="sec-title">Presenter Script &mdash; 5-Minute Live Demo Flow</h1>
    </div>
    <p class="sec-lead">
      Follow this timed four-stage choreography during the evaluation to showcase the native macOS UX, zero-host-JDK Java 21
      conversion fidelity, clean OOP/DSA source architecture, and live Maven test verification without any friction.
    </p>

    <div class="step-block">
      <div class="step-time">
        <span class="st-num">STEP 1</span>
        <span class="st-min">0:00 &ndash; 1:00</span>
      </div>
      <div class="step-content">
        <div class="step-title">Native macOS Application &amp; Radial Donut Gesture</div>
        <div class="step-text">
          <ul>
            <li>Show <code>/Applications/Converio.app</code> in Finder / Spotlight (fully self-contained bundle with Accessibility permission granted).</li>
            <li>Walk briefly through <strong>Donut toolbar</strong> (Light/Dark + dual faces), <strong>Presets</strong> (300 DPI + EXIF/ICC), and <strong>About</strong> (MIT attribution &amp; disabled upstream auto-updater).</li>
            <li>In Finder, <strong>hold <code>&#8997; Option</code> and drag a <code>.docx</code> or <code>.png</code> file</strong> &rarr; watch the Radial Donut appear at the cursor &rarr; drop onto <strong>PDF</strong> (or <strong>JPG</strong>) &rarr; open the crisp converted output immediately.</li>
          </ul>
        </div>
      </div>
    </div>

    <div class="step-block">
      <div class="step-time">
        <span class="st-num">STEP 2</span>
        <span class="st-min">1:00 &ndash; 2:30</span>
      </div>
      <div class="step-content">
        <div class="step-title">Live Standalone Java 21 CLI &amp; Studio Data Fidelity Proof</div>
        <div class="step-text">
          Run this exact Terminal sequence to prove the bundled <code>jlink</code> Java 21 runtime works with an empty <code>PATH</code> and preserves QNames, types, and leading zeros across <code>JSON &rarr; XML &rarr; CSV &rarr; JSON</code>:
        </div>
        <pre class="cmd-block"><span class="c-cmt"># 1. Show CLI version and detected offline engine stack</span>
<span class="c-cmd">converio</span> version &amp;&amp; <span class="c-cmd">converio</span> engines

<span class="c-cmt"># 2. Prove bundled jlink Java 21 runs with ZERO host Java &amp; ZERO host .NET</span>
mkdir -p /tmp/demo-converio
printf <span class="c-str">'[{{"First Name":"Ada","Score":99.5,"Active":true,"Zip":"00701"}}]\\n'</span> &gt; /tmp/demo-converio/sample.json
<span class="c-cmd">env -i</span> HOME="$HOME" PATH="/usr/bin:/bin" \\
  CONVERIO_JAVA_PLANNER=strict CONVERIO_JAVA_ENGINE=strict \\
  /Applications/Converio.app/Contents/MacOS/converio-cli \\
  convert /tmp/demo-converio/sample.json --to xml -o /tmp/demo-converio
cat /tmp/demo-converio/sample.xml

<span class="c-cmt"># 3. Round-trip XML -&gt; CSV -&gt; JSON (QNames, typed scalars, "00701" intact)</span>
<span class="c-cmd">converio</span> convert /tmp/demo-converio/sample.xml --to csv -o /tmp/demo-converio
<span class="c-cmd">converio</span> convert /tmp/demo-converio/sample.csv --to json -o /tmp/demo-converio
cat /tmp/demo-converio/sample.json</pre>
      </div>
    </div>

    <div class="step-block">
      <div class="step-time">
        <span class="st-num">STEP 3</span>
        <span class="st-min">2:30 &ndash; 4:00</span>
      </div>
      <div class="step-content">
        <div class="step-title">Java 21 Source Walkthrough &amp; Live JUnit 5 Execution</div>
        <div class="step-text">Open these four source files in the IDE to highlight real-world OOP, DSA, Concurrency, and DSP craftsmanship:</div>
        <div class="file-grid">
          <div class="file-chip">
            <code>.../registry/ConverterRegistry.java</code>
            <span>HashMap/HashSet dispatch + ReentrantReadWriteLock</span>
          </div>
          <div class="file-chip">
            <code>.../data/StructuredDataTreeProcessor.java</code>
            <span>Recursive DFS depth check, metrics &amp; flattening</span>
          </div>
          <div class="file-chip">
            <code>.../concurrency/BoundedConversionExecutor.java</code>
            <span>ArrayBlockingQueue, Semaphore &amp; cancel map</span>
          </div>
          <div class="file-chip">
            <code>.../strategy/ResizeTransformStrategy.java</code>
            <span>Two-pass separable Lanczos-3 sinc resampling</span>
          </div>
        </div>
        <pre class="cmd-block"><span class="c-cmt"># Run full Java 21 Maven reactor tests live (~3 seconds)</span>
<span class="c-cmd">mvn</span> -f /Users/rahulursnr/Converio/java/pom.xml test</pre>
      </div>
    </div>

    <div class="step-block" style="margin-bottom: 0;">
      <div class="step-time">
        <span class="st-num">STEP 4</span>
        <span class="st-min">4:00 &ndash; 5:00</span>
      </div>
      <div class="step-content">
        <div class="step-title">Architectural Synthesis &amp; Evaluator Close</div>
        <div class="step-text">
          Conclude by emphasizing that Converio delivers a <strong>shippable, zero-network desktop product</strong> where Java 21 powers
          graph route planning and studio-grade image/data engines seamlessly inside a self-contained macOS bundle&mdash;preserving 100%
          feature parity, MIT upstream attribution, and 3,100+ automated tests.
        </div>
      </div>
    </div>
  </div>
  {page_footer(8, total_pages)}
</section>

<!-- ==================== PAGE 9: VIVA Q&A & ATTRIBUTION ==================== -->
<section class="sheet">
  {page_header("07", "Viva Examination Q&A & Attribution")}
  <div class="page-body">
    <div class="sec-head">
      <span class="sec-num">07</span>
      <h1 class="sec-title">Viva Preparation Q&amp;A &amp; Documentation Index</h1>
    </div>
    <p class="sec-lead">
      Concise, technically grounded responses to the most likely architectural, security, concurrency, and software-engineering
      questions during project evaluation.
    </p>

    <div class="qa-list">
      <div class="qa-card">
        <div class="qa-q">Q1. Why build a Java 21 + .NET 10 hybrid instead of rewriting the entire application in Java?</div>
        <div class="qa-a">Rewriting Avalonia UI, cross-platform global input hooks, Finder Services, and 40+ specialized native codecs would take years and sacrifice stability. Isolating clean boundaries&mdash;multi-hop Dijkstra planning and modular ImageIO/Jackson conversion over versioned NDJSON stdio&mdash;delivers deep Java 21 OOP, DSA, and concurrency contributions while retaining 100% production feature parity.</div>
      </div>

      <div class="qa-card">
        <div class="qa-q">Q2. Why use NDJSON over stdin/stdout pipes instead of a local HTTP/REST microservice?</div>
        <div class="qa-a">Binding even a loopback TCP socket violates Converio&rsquo;s strict zero-network privacy invariant (enforced automatically by <code>CleanNoNetworkTests</code> via IL inspection) and triggers OS firewall prompts. Anonymous OS pipes require zero ports, zero network permissions, and cleanly support streaming progress frames and cooperative cancellation.</div>
      </div>

      <div class="qa-card">
        <div class="qa-q">Q3. How does the Java 21 engine guarantee thread safety, backpressure, and cancellation?</div>
        <div class="qa-a"><code>BoundedConversionExecutor</code> pairs a bounded <code>ArrayBlockingQueue</code> (failing fast with <code>ENGINE_OVERLOADED</code> under burst load), a <code>Semaphore</code> concurrency gate, and a <code>ConcurrentHashMap&lt;String, Future&lt;?&gt;&gt;</code> so incoming cancel messages interrupt the exact worker thread cleanly, while <code>ReentrantLock</code> serializes NDJSON stdout frames.</div>
      </div>

      <div class="qa-card">
        <div class="qa-q">Q4. How did you verify that the Java 21 route planner matches the original C# planner?</div>
        <div class="qa-a"><code>HybridJavaEngineGraphParityTests</code> runs all <strong>795</strong> live format conversion pairs through both the original C# <code>RoutePlanner</code> and <code>converio-planner.jar</code>, asserting bit-for-bit identical multi-hop step chains and total edge weights.</div>
      </div>

      <div class="qa-card">
        <div class="qa-q">Q5. How does /Applications/Converio.app run on machines without Java or .NET installed?</div>
        <div class="qa-a"><code>build/package-macos-converio.sh</code> invokes <code>jlink</code> to bundle a trimmed <code>47 MB</code> Java 21 LTS runtime inside <code>Contents/Resources/java-runtime</code> alongside self-contained <code>arm64</code> .NET 10 binaries, verified end-to-end under <code>env -i PATH=/usr/bin:/bin</code>.</div>
      </div>

      <div class="qa-card">
        <div class="qa-q">Q6. What specific upgrades raised output quality to studio-grade fidelity?</div>
        <div class="qa-a">Lossless full-resolution LibreOffice PDF export with metric-compatible font substitutions (23/23 exact pages), 300 DPI PDF rendering, binary EXIF auto-orientation, premultiplied-alpha separable Lanczos-3 resampling, 4:4:4 JPEG chroma, 92.6&times; LZW TIFF compression, Adaptive Median-Cut + Floyd-Steinberg GIF, and XXE-hardened DOM XML with reversible <code>_xHHHH_</code> QNames.</div>
      </div>
    </div>

    <h2 class="sub-title" style="margin-top: 2px;">Companion Technical Documentation in <code>docs/</code></h2>
    <div class="docs-grid">
      <div class="doc-pill">
        <code>CONVERIO-ARCHITECTURE.md</code>
        <span>Full hybrid architecture &amp; IPC spec</span>
      </div>
      <div class="doc-pill">
        <code>UML-CLASS-DIAGRAMS.md</code>
        <span>Class, component &amp; sequence UML</span>
      </div>
      <div class="doc-pill">
        <code>JAVA-OOP-AND-DSA.md</code>
        <span>Deep dive into OOP, DSA &amp; patterns</span>
      </div>
      <div class="doc-pill">
        <code>FEATURE-PARITY-MATRIX.md</code>
        <span>Format &amp; UI parity verification</span>
      </div>
      <div class="doc-pill">
        <code>TEST-REPORT.md</code>
        <span>Detailed automated test evidence</span>
      </div>
      <div class="doc-pill">
        <code>VIVA-PREPARATION.md</code>
        <span>Extended evaluator Q&amp;A bank</span>
      </div>
    </div>

    <div class="attribution-box">
      <div>
        <div class="attr-title">Open-Source License &amp; Upstream Attribution</div>
        <div class="attr-text">
          <strong>Converio</strong> is open-source software licensed under the <strong>MIT License</strong>, derived from
          <strong>KnifeLemon/Filee (v2.7.0)</strong> by Myeonggu Kim and contributors. Full upstream Git commit history,
          <code>LICENSE</code>, and <code>THIRD-PARTY-NOTICES.md</code> are preserved intact; upstream auto-updates are safely
          disabled so Converio builds are never overwritten.
        </div>
      </div>
      <div class="attr-badge">MIT LICENSE<br/>100% OFFLINE</div>
    </div>
  </div>
  {page_footer(9, total_pages)}
</section>

</body>
</html>
"""


def main() -> int:
    if not CHROME_BIN.is_file():
        print(f"ERROR: Google Chrome not found at {CHROME_BIN}", file=sys.stderr)
        return 1

    html_doc = build_html()

    with tempfile.TemporaryDirectory(prefix="converio-pdf-") as tmpdir:
        html_path = Path(tmpdir) / "converio-demo-guide.html"
        html_path.write_text(html_doc, encoding="utf-8")

        cmd = [
            str(CHROME_BIN),
            "--headless=new",
            "--disable-gpu",
            "--no-sandbox",
            "--no-pdf-header-footer",
            "--allow-file-access-from-files",
            f"--print-to-pdf={OUTPUT_PDF}",
            html_path.as_uri(),
        ]
        res = subprocess.run(cmd, capture_output=True, text=True)
        if res.returncode != 0:
            print("Chrome print-to-pdf failed:", res.stderr, file=sys.stderr)
            return res.returncode

    if not OUTPUT_PDF.is_file():
        print("ERROR: Output PDF was not created.", file=sys.stderr)
        return 1

    size_mb = OUTPUT_PDF.stat().st_size / (1024 * 1024)
    print(f"Generated: {OUTPUT_PDF} ({size_mb:.2f} MB)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
