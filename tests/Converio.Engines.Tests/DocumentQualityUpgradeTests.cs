// Automated regression tests verifying the production document conversion quality upgrades:
//  1. Horizontal-rule (booktabs / financial / CSS) table reconstruction in PDF → DOCX & PDF → XLSX
//     without pulling table caption paragraphs above the top rule into the table.
//  2. Running header & footer preservation as real Word header/footer parts (while keeping body blocks clean).
//  3. Expanded modern typography font-family resolution in PdfDocumentReader.
//  4. OCR image preprocessing (Radon skew angle estimation, deskewing, and noise detection).
//  5. Quality-aware PDF compression settings and lossless PNG vector backgrounds in editable PPTX slides.
//  6. LibreOffice PDF export bookmarks, hyperlink target preservation, and metric-compatible Office fonts.

using System.IO.Compression;
using System.Xml.Linq;
using Filee.Core.Conversion;
using Filee.Core.Presets;
using Filee.Engines.Hwp.Hwpx;
using Filee.Engines.Ocr;
using Filee.Engines.Office;
using Filee.Engines.Office.Sheets;
using Filee.Engines.Pdf;
using ImageMagick;
using ImageMagick.Drawing;
using static Filee.Engines.Tests.DocxAssert;

namespace Filee.Engines.Tests;

public class DocumentQualityUpgradeTests(EngineFixture fx) : IClassFixture<EngineFixture>
{
    private async Task<string> ConvertAsync(string input, string target, Preset? preset = null)
    {
        var p = preset ?? new Preset { TargetFormat = target };
        var job = await fx.ConvertAsync([input], p);
        Assert.True(job.State == JobState.Completed, string.Join("; ", job.Files.Select(f => $"{f.ErrorKey} {f.ErrorDetail}")));
        return job.Outputs.Single();
    }

    /// <summary>
    /// Creates a financial-style PDF with a caption above a 4-column horizontal-rule-only (booktabs) table
    /// (NO vertical grid lines), plus repeating running headers and footers across 2 pages.
    /// </summary>
    private static string BooktabsPdf(string folder)
    {
        var pdf = new PdfBuilder();
        var body = pdf.Font();
        var bold = pdf.Font(bold: true);

        // Page 1
        pdf.NewPage();
        pdf.Line("CONVERIO AUDIT HEADER 2026", 8.5, body, 50, 30);
        pdf.Line("Table 1. Quarterly Revenue Breakdown (Booktabs Style)", 11, bold, 50, 108);

        double[] xs = [50, 200, 330, 440];
        double[] ys = [122, 146, 170, 194, 218];
        foreach (var y in ys)
            pdf.Rule(50, y, 540, y);

        string[][] rows =
        [
            ["Region", "Revenue", "Growth", "Margin"],
            ["North America", "$1,420,500", "18.4%", "34.2%"],
            ["Europe & UK", "$985,200", "14.1%", "31.8%"],
            ["Asia Pacific", "$764,800", "26.7%", "29.5%"],
        ];
        for (var r = 0; r < rows.Length; r++)
        {
            for (var c = 0; c < rows[r].Length; c++)
                pdf.Line(rows[r][c], 10, r == 0 ? bold : body, xs[c] + 4, ys[r] + 16);
        }
        pdf.Paragraph("Booktabs tables have horizontal rules only and must reconstruct cleanly into Word and Excel.", 10.5, body, 50, 250, 490, 14);
        pdf.Line("Converio Fidelity Suite — Confidential", 8.5, body, 190, 816);

        // Page 2
        pdf.NewPage();
        pdf.Line("CONVERIO AUDIT HEADER 2026", 8.5, body, 50, 30);
        pdf.Paragraph("Second page body content confirming running headers and footers repeat cleanly.", 10.5, body, 50, 90, 490, 14);
        pdf.Line("Converio Fidelity Suite — Confidential", 8.5, body, 190, 816);

        return pdf.Save(Path.Combine(folder, "booktabs.pdf"));
    }

    [Fact]
    public async Task Booktabs_horizontal_rule_table_reconstructs_in_docx_and_preserves_caption_and_headers()
    {
        var pdf = BooktabsPdf(fx.NewFolder());
        var docx = await ConvertAsync(pdf, "docx");

        ValidPackage(docx);
        var model = ReadBack(docx);

        // Table is reconstructed as a genuine 4x4 Word table (NOT flattened into paragraphs).
        var table = Assert.Single(model.Sections.SelectMany(s => s.Blocks).OfType<HTable>());
        Assert.Equal(4, table.Rows.Count);
        Assert.Equal(4, table.ColumnCount);
        Assert.Equal("Region", string.Concat(Paragraphs(table.Rows[0].Cells[0].Blocks).Select(TextOf)).Trim());
        Assert.Equal("$1,420,500", string.Concat(Paragraphs(table.Rows[1].Cells[1].Blocks).Select(TextOf)).Trim());

        // Caption above top rule stays a regular paragraph outside the table.
        var bodyTexts = Paragraphs(model.Sections.SelectMany(s => s.Blocks)).Select(p => TextOf(p).Trim()).ToList();
        Assert.Contains(bodyTexts, t => t.Contains("Table 1. Quarterly Revenue Breakdown", StringComparison.Ordinal));

        // Running header and footer are preserved as genuine Word header/footer XML parts.
        using var zip = ZipFile.OpenRead(docx);
        Assert.Contains(zip.Entries, e => e.FullName.StartsWith("word/header", StringComparison.Ordinal));
        Assert.Contains(zip.Entries, e => e.FullName.StartsWith("word/footer", StringComparison.Ordinal));
    }

    [Fact]
    public async Task Booktabs_horizontal_rule_table_extracts_typed_numbers_to_xlsx()
    {
        var pdf = BooktabsPdf(fx.NewFolder());
        var xlsx = await ConvertAsync(pdf, "xlsx");

        var book = XlsxReader.Read(xlsx);
        var sheet = Assert.Single(book.Sheets);
        Assert.Equal("Region", sheet.Get(0, 0)!.Text);
        Assert.Equal("North America", sheet.Get(1, 0)!.Text);
        // Currency and percentage cells become genuine numeric values, not raw strings.
        Assert.Equal(1420500.0, sheet.Get(1, 1)!.Value!.Value, 1);
        Assert.Equal(0.184, sheet.Get(1, 2)!.Value!.Value, 6);
    }

    [Fact]
    public async Task Editable_pdf_to_pptx_uses_lossless_png_for_clean_vector_backgrounds()
    {
        var pdf = BooktabsPdf(fx.NewFolder());
        var pptx = await ConvertAsync(pdf, "pptx");

        using var zip = ZipFile.OpenRead(pptx);
        Assert.Contains(zip.Entries, e => e.FullName.StartsWith("ppt/media/image", StringComparison.Ordinal) && e.FullName.EndsWith(".png", StringComparison.Ordinal));
    }

    [Theory]
    [InlineData("ABCDEF+SourceSansPro-Bold", "Source Sans Pro")]
    [InlineData("GHIJKL+OpenSans-Regular", "Open Sans")]
    [InlineData("MNOPQR+JetBrainsMono-Medium", "JetBrains Mono")]
    [InlineData("STUVWX+SFProDisplay-Semibold", "SF Pro Display")]
    [InlineData("YZABCD+HelveticaNeue-Bold", "Helvetica Neue")]
    [InlineData("Calibri-Bold", "Calibri")]
    public void Modern_pdf_font_names_map_to_clean_office_families(string postScriptName, string expected)
    {
        Assert.Equal(expected, PdfDocumentReader.FontFamily(postScriptName));
    }

    [Fact]
    public void Pdf_compressor_uses_quality_aware_settings_at_standard_dpis()
    {
        Assert.Equal((72, 65), PdfCompressor.Settings(PdfCompression.Screen));
        Assert.Equal((150, 78), PdfCompressor.Settings(PdfCompression.Ebook));
        Assert.Equal((300, 92), PdfCompressor.Settings(PdfCompression.Print));
    }

    [Fact]
    public void LibreOffice_profile_enables_bookmarks_links_and_metric_font_substitutions()
    {
        var dir = fx.NewFolder();
        LibreOfficeProfile.Apply(dir);
        var xcu = XDocument.Load(LibreOfficeProfile.ConfigurationFile(dir));
        var xml = xcu.ToString();

        Assert.Contains("ExportBookmarks", xml);
        Assert.Contains("ConvertOOoTargetToPDFTarget", xml);
        Assert.Contains("UseLosslessCompression", xml);
        Assert.Contains("Liberation Sans", xml);
        Assert.Contains("Liberation Serif", xml);
        Assert.Contains("Carlito", xml);
        Assert.Contains("Caladea", xml);
    }

    [Fact]
    public async Task Ocr_preprocessor_detects_skew_and_noise_on_tilted_scan()
    {
        var dir = fx.NewFolder();
        var path = Path.Combine(dir, "skewed.png");
        using (var img = new MagickImage(MagickColors.White, 1200, 800))
        {
            // Draw crisp horizontal text-like dark bars, then rotate 4 degrees and add Gaussian noise.
            var draw = new Drawables().FillColor(MagickColors.Black);
            for (var y = 140; y <= 620; y += 60)
                draw.Rectangle(140, y, 1040, y + 18);
            img.Draw(draw);
            img.BackgroundColor = MagickColors.White;
            img.Rotate(4.0);
            img.AddNoise(NoiseType.Gaussian, 0.45);
            img.Write(path, MagickFormat.Png24);
        }

        var result = await OcrImagePreprocessor.PrepareAsync(path, null, null, TestContext.Current.CancellationToken);
        Assert.True(result.Denoised);
        Assert.True(Math.Abs(result.DeskewDegrees) >= 1.5, $"Expected deskew angle near -4°, got {result.DeskewDegrees:F2}°");
    }
}
