import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI

/// Photographic styles. The system's styles are not available to third-party apps,
/// so these are rendered with Core Image (identically in the live preview and in the
/// saved photo). Each style is further tuned by the Tone/Color pad and Intensity.
enum PhotoStyle: String, CaseIterable, Identifiable, Codable {
    case standard, amber, gold, roseGold, neutral, coolRose, cool, warm
    case vibrant, richContrast, luminous, dramatic, quiet, ethereal
    case mutedBW, starkBW

    var id: String { rawValue }

    var title: String {
        switch self {
        case .standard: return String(localized: "Standard")
        case .amber: return String(localized: "Amber")
        case .gold: return String(localized: "Gold")
        case .roseGold: return String(localized: "Rose Gold")
        case .neutral: return String(localized: "Neutral")
        case .coolRose: return String(localized: "Cool Rose")
        case .cool: return String(localized: "Cool")
        case .warm: return String(localized: "Warm")
        case .vibrant: return String(localized: "Vibrant")
        case .richContrast: return String(localized: "Rich Contrast")
        case .luminous: return String(localized: "Luminous")
        case .dramatic: return String(localized: "Dramatic")
        case .quiet: return String(localized: "Quiet")
        case .ethereal: return String(localized: "Ethereal")
        case .mutedBW: return String(localized: "Muted B&W")
        case .starkBW: return String(localized: "Stark B&W")
        }
    }

    var isMonochrome: Bool { self == .mutedBW || self == .starkBW }

    /// Swatch used by the style picker.
    var swatch: [Color] {
        switch self {
        case .standard: return [.white.opacity(0.9), .gray]
        case .amber: return [Color(red: 1, green: 0.75, blue: 0.4), Color(red: 0.6, green: 0.35, blue: 0.1)]
        case .gold: return [Color(red: 1, green: 0.85, blue: 0.35), Color(red: 0.7, green: 0.5, blue: 0.1)]
        case .roseGold: return [Color(red: 1, green: 0.75, blue: 0.7), Color(red: 0.7, green: 0.4, blue: 0.4)]
        case .neutral: return [Color(white: 0.85), Color(white: 0.45)]
        case .coolRose: return [Color(red: 0.95, green: 0.75, blue: 0.85), Color(red: 0.45, green: 0.45, blue: 0.7)]
        case .cool: return [Color(red: 0.7, green: 0.85, blue: 1), Color(red: 0.2, green: 0.35, blue: 0.6)]
        case .warm: return [Color(red: 1, green: 0.8, blue: 0.6), Color(red: 0.7, green: 0.4, blue: 0.25)]
        case .vibrant: return [Color(red: 1, green: 0.35, blue: 0.4), Color(red: 0.2, green: 0.6, blue: 1)]
        case .richContrast: return [Color(white: 0.95), Color(white: 0.08)]
        case .luminous: return [Color(white: 1), Color(red: 0.85, green: 0.85, blue: 0.75)]
        case .dramatic: return [Color(red: 0.55, green: 0.55, blue: 0.6), Color(white: 0.05)]
        case .quiet: return [Color(red: 0.85, green: 0.82, blue: 0.78), Color(red: 0.5, green: 0.5, blue: 0.48)]
        case .ethereal: return [Color(red: 0.95, green: 0.95, blue: 1), Color(red: 0.7, green: 0.75, blue: 0.85)]
        case .mutedBW: return [Color(white: 0.8), Color(white: 0.35)]
        case .starkBW: return [Color(white: 1), Color(white: 0)]
        }
    }
}

struct StyleParameters: Equatable {
    var style: PhotoStyle = .standard
    /// -1 ... 1, the vertical axis of the style pad (shadows / contrast).
    var tone: Double = 0
    /// -1 ... 1, the horizontal axis of the style pad (colour intensity).
    var color: Double = 0
    /// 0 ... 1, the palette slider.
    var intensity: Double = 1

    var isIdentity: Bool { style == .standard && abs(tone) < 0.01 && abs(color) < 0.01 }
}

enum StyleRenderer {
    static func apply(_ p: StyleParameters, to input: CIImage) -> CIImage {
        guard !p.isIdentity else { return input }
        var image = input
        let k = Float(p.intensity)

        switch p.style {
        case .standard:
            break
        case .amber:
            image = temperature(image, warmth: 900 * k, tint: 8 * k)
            image = colorControls(image, saturation: 1 + 0.05 * k, contrast: 1 + 0.04 * k)
        case .gold:
            image = temperature(image, warmth: 700 * k, tint: -6 * k)
            image = vibrance(image, 0.25 * k)
        case .roseGold:
            image = temperature(image, warmth: 450 * k, tint: 22 * k)
            image = colorControls(image, saturation: 1 - 0.05 * k, contrast: 1.0)
        case .neutral:
            image = temperature(image, warmth: -250 * k, tint: 0)
            image = colorControls(image, saturation: 1 - 0.12 * k, contrast: 1 - 0.03 * k)
        case .coolRose:
            image = temperature(image, warmth: -500 * k, tint: 18 * k)
        case .cool:
            image = temperature(image, warmth: -800 * k, tint: -4 * k)
        case .warm:
            image = temperature(image, warmth: 650 * k, tint: 4 * k)
        case .vibrant:
            image = vibrance(image, 0.45 * k)
            image = colorControls(image, saturation: 1 + 0.12 * k, contrast: 1 + 0.03 * k)
        case .richContrast:
            image = shadows(image, shadow: -0.25 * k, highlight: 0.95)
            image = colorControls(image, saturation: 1 + 0.08 * k, contrast: 1 + 0.12 * k)
        case .luminous:
            image = shadows(image, shadow: 0.35 * k, highlight: 0.9)
            image = exposure(image, 0.15 * k)
            image = colorControls(image, saturation: 1 - 0.04 * k, contrast: 1 - 0.06 * k)
        case .dramatic:
            image = colorControls(image, saturation: 1 - 0.3 * k, contrast: 1 + 0.18 * k)
            image = exposure(image, -0.15 * k)
        case .quiet:
            image = colorControls(image, saturation: 1 - 0.28 * k, contrast: 1 - 0.14 * k)
            image = fade(image, amount: 0.06 * k)
        case .ethereal:
            image = shadows(image, shadow: 0.4 * k, highlight: 0.85)
            image = temperature(image, warmth: -200 * k, tint: 6 * k)
            image = colorControls(image, saturation: 1 - 0.25 * k, contrast: 1 - 0.1 * k)
        case .mutedBW:
            image = mono(image)
            image = colorControls(image, saturation: 0, contrast: 1 - 0.1 * k)
            image = fade(image, amount: 0.04 * k)
        case .starkBW:
            image = mono(image)
            image = colorControls(image, saturation: 0, contrast: 1 + 0.3 * k)
        }

        // Tone: negative lifts shadows / softens, positive deepens shadows / adds contrast.
        if abs(p.tone) > 0.01 {
            let t = Float(p.tone)
            image = shadows(image, shadow: -0.45 * t, highlight: 1 - max(0, -t) * 0.1)
            image = colorControls(image, saturation: 1, contrast: 1 + 0.1 * t)
        }
        // Color: saturation of the palette.
        if abs(p.color) > 0.01 && !p.style.isMonochrome {
            let c = Float(p.color)
            image = c > 0 ? vibrance(image, 0.6 * c) : colorControls(image, saturation: 1 + 0.6 * c, contrast: 1)
        }
        return image.cropped(to: input.extent)
    }

    // MARK: building blocks

    private static func temperature(_ image: CIImage, warmth: Float, tint: Float) -> CIImage {
        let f = CIFilter.temperatureAndTint()
        f.inputImage = image
        f.neutral = CIVector(x: 6500, y: 0)
        f.targetNeutral = CIVector(x: CGFloat(6500 - warmth), y: CGFloat(-tint))
        return f.outputImage ?? image
    }

    private static func colorControls(_ image: CIImage, saturation: Float, contrast: Float, brightness: Float = 0) -> CIImage {
        let f = CIFilter.colorControls()
        f.inputImage = image
        f.saturation = saturation
        f.contrast = contrast
        f.brightness = brightness
        return f.outputImage ?? image
    }

    private static func vibrance(_ image: CIImage, _ amount: Float) -> CIImage {
        let f = CIFilter.vibrance()
        f.inputImage = image
        f.amount = amount
        return f.outputImage ?? image
    }

    private static func shadows(_ image: CIImage, shadow: Float, highlight: Float) -> CIImage {
        let f = CIFilter.highlightShadowAdjust()
        f.inputImage = image
        f.shadowAmount = shadow
        f.highlightAmount = highlight
        return f.outputImage ?? image
    }

    private static func exposure(_ image: CIImage, _ ev: Float) -> CIImage {
        let f = CIFilter.exposureAdjust()
        f.inputImage = image
        f.ev = ev
        return f.outputImage ?? image
    }

    private static func mono(_ image: CIImage) -> CIImage {
        let f = CIFilter.photoEffectMono()
        f.inputImage = image
        return f.outputImage ?? image
    }

    /// Lifts the black point slightly (a matte look).
    private static func fade(_ image: CIImage, amount: Float) -> CIImage {
        let f = CIFilter.toneCurve()
        f.inputImage = image
        f.point0 = CGPoint(x: 0, y: CGFloat(amount))
        f.point1 = CGPoint(x: 0.25, y: 0.25 + CGFloat(amount) * 0.5)
        f.point2 = CGPoint(x: 0.5, y: 0.5)
        f.point3 = CGPoint(x: 0.75, y: 0.75)
        f.point4 = CGPoint(x: 1, y: 1 - CGFloat(amount) * 0.3)
        return f.outputImage ?? image
    }
}
