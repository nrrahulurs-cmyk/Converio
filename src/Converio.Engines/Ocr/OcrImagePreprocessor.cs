// Image preprocessing for scanned PDFs and photographs before OCR:
//  - Detects and removes salt-and-pepper scanner speckle noise and normalizes low contrast when the page is noisy.
//  - Estimates and corrects skew angles (0.35°..15°) using ImageMagick's Radon-transform deskew on a clean white canvas.
//  - Detects 90° / 180° / 270° page rotation via Tesseract OSD (when osd.traineddata is available) and turns pages upright.
// Clean, already-straight born-digital or high-contrast scans pass through untouched so sharp glyphs are never blurred.

using System.Globalization;
using System.Text.RegularExpressions;
using ImageMagick;

namespace Filee.Engines.Ocr;

internal static class OcrImagePreprocessor
{
    private const double MinSkewDegrees = 0.35;
    private const double MaxSkewDegrees = 15.0;
    private const double MinOsdConfidence = 1.5;

    private static readonly Regex RotatePattern = new(@"Rotate:\s*(90|180|270)\b", RegexOptions.Compiled | RegexOptions.CultureInvariant);
    private static readonly Regex ConfidencePattern = new(@"Orientation confidence:\s*([0-9]+(?:\.[0-9]+)?)", RegexOptions.Compiled | RegexOptions.CultureInvariant);

    /// <summary>Result of preprocessing a single scanned page image prior to OCR.</summary>
    internal sealed record PreparedPage(string ImagePath, int RotatedDegrees, double DeskewDegrees, bool Denoised);

    /// <summary>
    /// Preprocesses <paramref name="imagePath"/> in place (or writes an updated PNG to <paramref name="imagePath"/>):
    /// 1) Detects 90°/180°/270° rotation via Tesseract OSD (when available) and rotates upright;
    /// 2) Deskews tilted scans (0.35°..15°) onto a white canvas;
    /// 3) Removes scanner speckle noise and normalizes uneven contrast when noise/low contrast is detected.
    /// Never throws on preprocessing failure: falls back cleanly to the original image.
    /// </summary>
    public static async Task<PreparedPage> PrepareAsync(
        string imagePath,
        string? tesseractExecutable,
        string? osdDirectory,
        CancellationToken cancellationToken)
    {
        var rotated = 0;
        var deskewed = 0.0;
        var denoised = false;

        try
        {
            // Step 1: Optional 90°/180°/270° orientation detection using Tesseract OSD (--psm 0).
            if (!string.IsNullOrEmpty(tesseractExecutable) && !string.IsNullOrEmpty(osdDirectory)
                && File.Exists(Path.Combine(osdDirectory, "osd.traineddata")))
            {
                rotated = await DetectQuarterTurnAsync(tesseractExecutable, osdDirectory, imagePath, cancellationToken);
            }

            using var image = new MagickImage(imagePath);
            var modified = false;

            if (rotated is 90 or 180 or 270)
            {
                image.BackgroundColor = MagickColors.White;
                image.Rotate(rotated);
                image.ResetPage();
                modified = true;
            }

            // Step 2: Check for noise / uneven background lighting before deskewing.
            var noisy = LooksNoisyOrLowContrast(image);
            if (noisy)
            {
                // An explicit 3x3 median filter eliminates salt-and-pepper scanner specks cleanly without eroding glyph
                // stems, and black/white point leveling pushes uneven off-white paper grain cleanly to pure white.
                image.Statistic(StatisticType.Median, 3, 3);
                image.Level(new Percentage(12), new Percentage(85));
                denoised = true;
                modified = true;
            }

            // Step 3: Radon-transform skew estimation & correction (0.35°..15°).
            var skew = EstimateSkewAngle(image);
            if (Math.Abs(skew) >= MinSkewDegrees && Math.Abs(skew) <= MaxSkewDegrees)
            {
                image.BackgroundColor = MagickColors.White;
                image.VirtualPixelMethod = VirtualPixelMethod.White;
                image.FilterType = FilterType.Catrom;
                image.Rotate(skew);
                image.ResetPage();
                deskewed = skew;
                modified = true;
            }

            if (modified)
            {
                image.Alpha(AlphaAction.Remove);
                image.Write(imagePath, MagickFormat.Png24);
            }
        }
        catch (Exception ex) when (ex is not OperationCanceledException)
        {
            // Keep the original rendered page image if preprocessing hits an unexpected image format edge case.
        }

        return new PreparedPage(imagePath, rotated, deskewed, denoised);
    }

    /// <summary>
    /// Estimates skew angle (degrees) on a grayscale binarized clone so deskew is fast and accurate even on noisy scans.
    /// </summary>
    internal static double EstimateSkewAngle(MagickImage source)
    {
        try
        {
            using var probe = (MagickImage)source.Clone();
            probe.ColorSpace = ColorSpace.Gray;
            // Downscale very large scans for fast Radon skew detection (preserving angle accuracy).
            if (Math.Max(probe.Width, probe.Height) > 1600)
                probe.Resize(new MagickGeometry(1600, 1600));
            probe.Despeckle();
            probe.Deskew(new Percentage(40));
            var raw = probe.GetArtifact("deskew:angle");
            if (double.TryParse(raw, NumberStyles.Float, CultureInfo.InvariantCulture, out var angle) && double.IsFinite(angle))
                return angle;
        }
        catch (MagickException)
        {
        }
        return 0.0;
    }

    /// <summary>
    /// Heuristic detector for noisy / grainy / uneven-lighting scans: measures median-vs-pixel local variance on an
    /// un-resized native-pixel crop (never downscaled, since downscaling averages away speckle/Gaussian noise) so
    /// crisp born-digital pages stay untouched while noisy scans are reliably cleaned.
    /// </summary>
    internal static bool LooksNoisyOrLowContrast(MagickImage source)
    {
        try
        {
            using var gray = (MagickImage)source.Clone();
            gray.ColorSpace = ColorSpace.Gray;
            var cw = Math.Min(gray.Width, 640u);
            var ch = Math.Min(gray.Height, 640u);
            var ox = (int)((gray.Width - cw) / 2);
            var oy = (int)((gray.Height - ch) / 2);
            gray.Crop(new MagickGeometry(ox, oy, cw, ch));
            gray.ResetPage();

            using var blurred = (MagickImage)gray.Clone();
            blurred.Statistic(StatisticType.Median, 3, 3);

            var diff = gray.Compare(blurred, ErrorMetric.MeanAbsolute);
            // Born-digital pages have almost zero high-frequency noise (diff ~0.000-0.004);
            // Gaussian/speckle scanner noise exceeds 0.006 on native pixels.
            if (diff > 0.006)
                return true;

            var stats = gray.Statistics().Composite();
            var range = (stats.Maximum - stats.Minimum) / Quantum.Max;
            return range < 0.72;
        }
        catch (MagickException)
        {
            return false;
        }
    }

    /// <summary>
    /// Runs Tesseract's Orientation and Script Detection (--psm 0) and returns 90, 180, or 270 when a quarter-turn
    /// rotation is detected with sufficient confidence; 0 otherwise.
    /// </summary>
    private static async Task<int> DetectQuarterTurnAsync(
        string tesseractExecutable,
        string osdDirectory,
        string imagePath,
        CancellationToken cancellationToken)
    {
        var folder = Path.GetDirectoryName(imagePath);
        var fileName = Path.GetFileName(imagePath);
        if (string.IsNullOrEmpty(folder) || string.IsNullOrEmpty(fileName))
            return 0;

        try
        {
            var result = await TesseractConverter.RunTesseractAsync(
                tesseractExecutable,
                folder,
                [fileName, "stdout", "--tessdata-dir", osdDirectory, "--psm", "0"],
                cancellationToken);
            var combined = result.StandardOutput + "\n" + result.StandardError;
            var rotateMatch = RotatePattern.Match(combined);
            if (!rotateMatch.Success)
                return 0;
            var confMatch = ConfidencePattern.Match(combined);
            if (confMatch.Success
                && double.TryParse(confMatch.Groups[1].Value, NumberStyles.Float, CultureInfo.InvariantCulture, out var confidence)
                && confidence < MinOsdConfidence)
                return 0;
            return int.Parse(rotateMatch.Groups[1].Value, CultureInfo.InvariantCulture);
        }
        catch (Exception ex) when (ex is not OperationCanceledException)
        {
            return 0;
        }
    }
}
