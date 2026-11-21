package io.github.bookcut.studio.engine.color

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import io.github.bookcut.studio.core.model.ColorNode
import io.github.bookcut.studio.core.model.ColorNodeGraph
import io.github.bookcut.studio.core.model.PowerWindowShape
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs

/**
 * Hardware-Accelerated OpenGL ES 3.0 (`#version 300 es`) 26-Step YRGB Node Shader & Renderer (`engine/color`).
 *
 * Executes BookCut Studio's real-time GPU Color Node pipeline on Android / Google Book OS GPUs:
 * - Vertex Stage ([ResolveGlColorShader.VERTEX_SHADER_ES30]): aspect-corrected Step 25 Node Sizing UV affine transform
 *   around `(0.5, 0.5)` with Pan, Tilt, Zoom, X/Y Scale, Rotation, and Horizontal/Vertical Flip.
 * - Fragment Stage ([ResolveGlColorShader.FRAGMENT_SHADER_ES30]): 3x3 Gaussian Blur/Sharpen (`0.50` unity),
 *   5-tap edge-preserving Spatial NR & Midtone Detail, Shadow/Highlight recovery, Color Boost, Temp/Tint,
 *   6-Zone + Global Photometric HDR EV grading (`0 EV = 0.18` linear), Lift/Gamma/Gain + YRGB Lum Mix,
 *   Contrast/Pivot (`0.435` unity), Log Wheels + Offset (`25.0` unity), YCbCr Hue/Sat (`50.0` unity),
 *   exact 4-vertex `texelFetch` Tetrahedral `sampler3D` LUT (`GL_RGB16F`), 7-paddle subtractive ColorSlice + Warper,
 *   3x3 RGB Mixer, exponential Soft Clip, and HSL Qualifier + PowerWindow + Key Output compositing.
 * -Note: GLSL source literals remain pure ASCII per GLSL ES 3.00 Section 3.1 character-set rules for strict mobile GPU drivers.
 *
 * BookCut Studio ハードウェアアクセラレーション対応 OpenGL ES 3.0 (`#version 300 es`) 26ステップ YRGB ノードシェーダー＆レンダラー (`engine/color`)。
 * - 頂点シェーダー ([ResolveGlColorShader.VERTEX_SHADER_ES30])：`(0.5, 0.5)` を中心としたアスペクト補正付き Step 25 ノードサイジング UV 変換。
 * - フラグメントシェーダー ([ResolveGlColorShader.FRAGMENT_SHADER_ES30])：Step 24 ブラー/シャープ (`0.50` がユニティ)、
 *   Step 3 空間ノイズリダクション＆Step 10 ミッドトーンディテール、Step 9 シャドウ/ハイライト、Step 11 カラーブースト、
 *   Step 12 色温度/ティント、Step 13 測光EV 6ゾーンHDRパレット、Step 14 Lift/Gamma/Gain＋YRGB輝度ミックス、
 *   Step 15 コントラスト/ピボット (`0.435`)、Step 17 Logホイール＋オフセット (`25.0`)、Step 18 YCbCr 色相/彩度 (`50.0`)、
 *   Step 19 `GL_RGB16F` 3Dテクスチャに対する `texelFetch` 厳密4頂点テトラヘドラル補間、Step 21 減法混色 ColorSlice＋Warper、
 *   Step 22 3x3 RGBミキサー、Step 23 指数関数ソフトクリップ、Step 26 HSLクオリファイア＋PowerWindow＋キー合成を実行します。
 * - モバイルGPUドライバの厳格な文字集合仕様（GLSL ES 3.00 第3.1節）を遵守するため、GLSL文字列内部は純粋なASCIIのみで構成しています。
 */
object ResolveGlColorShader {

    /**
     * OpenGL ES 3.0 vertex shader computing raw `vRawUv` (for Step 26 Qualifier/Window) and aspect-corrected
     * `vSizedUv` (for Step 25 Node Sizing).
     *
     * Step 26 クオリファイア/ウィンドウ用の未変換UV (`vRawUv`) と、Step 25 ノードサイジング用の
     * アスペクト補正済みUV (`vSizedUv`) を並列算出する OpenGL ES 3.0 頂点シェーダー。
     */
    val VERTEX_SHADER_ES30: String = """
        #version 300 es
        precision highp float;

        layout(location = 0) in vec2 aPosition;
        layout(location = 1) in vec2 aTexCoord;

        uniform float uNodeZoom;
        uniform vec2 uNodeScaleXY;
        uniform ivec2 uNodeFlipHV;
        uniform vec2 uNodePanTilt;
        uniform float uNodeRotateRad;
        uniform float uViewportAspect;

        out vec2 vRawUv;
        out vec2 vSizedUv;

        void main() {
            gl_Position = vec4(aPosition, 0.0, 1.0);
            vRawUv = aTexCoord;

            // Step 25: Node Sizing UV transform around (0.5, 0.5)
            vec2 centered = aTexCoord - vec2(0.5) - uNodePanTilt;
            centered.x *= uViewportAspect;
            float c = cos(-uNodeRotateRad);
            float s = sin(-uNodeRotateRad);
            vec2 rot = vec2(centered.x * c - centered.y * s, centered.x * s + centered.y * c);
            vec2 effScale = max(vec2(uNodeZoom) * max(uNodeScaleXY, vec2(0.05)), vec2(0.05));
            rot /= effScale;
            rot.x /= max(uViewportAspect, 0.001);
            if (uNodeFlipHV.x == 1) rot.x = -rot.x;
            if (uNodeFlipHV.y == 1) rot.y = -rot.y;
            vSizedUv = rot + vec2(0.5);
        }
    """.trimIndent()

    /**
     * OpenGL ES 3.0 fragment shader implementing the 26-step Scene-Referred YRGB corrector pipeline
     * and exact 4-vertex Tetrahedral 3D LUT sampling via `texelFetch(uLut3D, ...)`.
     *
     * 26ステップのシーンリファードYRGBコレクター順序および `texelFetch(uLut3D, ...)` による
     * 厳密な4頂点テトラヘドラル3D LUT補間を実装する OpenGL ES 3.0 フラグメントシェーダー。
     */
    val FRAGMENT_SHADER_ES30: String = """
        #version 300 es
        precision highp float;
        precision highp sampler3D;

        in vec2 vRawUv;
        in vec2 vSizedUv;

        uniform sampler2D uSourceTex;
        uniform sampler3D uLut3D;

        uniform int uBypassGrade;
        uniform vec2 uTexelSize;
        uniform float uViewportAspect;

        // Steps 3, 9, 10, 11, 12: Spatial NR, Shadows/Highlights, Midtone Detail, Color Boost, Temp/Tint
        uniform vec2 uSpatialNr;          // (nrLuma, nrChroma) 0..100
        uniform vec2 uShadowsHighlights;  // (-100..100, -100..100)
        uniform float uMidtoneDetail;     // -100..100
        uniform float uColorBoost;        // -100..100
        uniform vec2 uTempTint;           // (temp -4000..4000, tint -150..150)

        // Step 13: HDR Zones (Global + 6 Photometric EV Zones)
        uniform float uHdrGlobalExp;
        uniform vec4 uHdrZonesA;          // (black, shadow, light, highlight)
        uniform float uHdrDarkExp;
        uniform float uHdrSpecularExp;
        uniform vec3 uHdrContrastPivotBlack; // (contrast, pivotEv, blackOffset)

        // Step 14: Primaries Lift / Gamma / Gain + Lum Mix
        uniform vec4 uLiftYRGB;           // (Y, R, G, B)
        uniform vec4 uGammaYRGB;          // (Y, R, G, B)
        uniform vec4 uGainYRGB;           // (Y, R, G, B)
        uniform float uLumMix;            // 0..100 (100 = YRGB luma-preserving)

        // Step 15: Contrast & Pivot (0.435 unity)
        uniform vec2 uContrastPivot;      // (contrast, pivot)

        // Step 17: Log Controls + Offset (25.0 unity, ignores uLumMix!)
        uniform vec3 uOffsetRGB;          // raw UI values (25.0 = unity)
        uniform vec3 uLogShadow;
        uniform vec3 uLogMidtone;
        uniform vec3 uLogHighlight;
        uniform vec2 uLogRanges;          // (lowRange 0.33, highRange 0.55)

        // Step 18: Hue & Saturation (50.0 unity)
        uniform vec2 uHueSat;             // (hue 0..100, sat 0..100)

        // Step 19: 3D LUT (Tetrahedral via texelFetch + sampler3D fallback)
        uniform int uHasLut3D;
        uniform int uLutSize;
        uniform vec3 uLutDomainMin;
        uniform vec3 uLutDomainMax;

        // Step 21: ColorSlice & Color Warper
        uniform vec2 uColorSliceGlobal;   // (center, globalSat)
        uniform vec3 uSliceRed;           // (density, sat, hueShift)
        uniform vec3 uSliceSkin;
        uniform vec3 uSliceYellow;
        uniform vec3 uSliceGreen;
        uniform vec3 uSliceCyan;
        uniform vec3 uSliceBlue;
        uniform vec3 uSliceMagenta;
        uniform vec2 uWarper;             // (hueShiftDeg, chromaScale)

        // Step 22: RGB Mixer
        uniform mat3 uRgbMixer;           // column-major 3x3
        uniform int uRgbMonochrome;
        uniform int uRgbPreserveLuma;

        // Step 23: Soft Clip & Step 24: Blur/Sharpen (0.50 unity!)
        uniform vec2 uSoftClip;           // (low, high)
        uniform vec2 uSoftClipSoftness;   // (lowSoft, highSoft)
        uniform float uBlurRadius;        // 0.50 = unity; <0.50 sharpens; >0.50 blurs

        // Step 26: HSL Qualifier + PowerWindow + Key Output Gain/Offset/Invert
        uniform int uQualEnabled;
        uniform vec3 uQualHue;            // (center, width, softness)
        uniform vec3 uQualSat;            // (low, high, softness)
        uniform vec3 uQualLum;            // (low, high, softness)
        uniform int uQualInvert;

        uniform int uWinEnabled;
        uniform int uWinShape;            // 0=Linear, 1=Circle, 2=Polygon/Curve, 3=Gradient
        uniform vec2 uWinCenter;
        uniform vec2 uWinRadius;
        uniform float uWinRotateRad;
        uniform float uWinSoftness;
        uniform float uWinOpacity;
        uniform int uWinInvert;

        uniform vec2 uKeyGainOffset;      // (gain 1.0, offset 0.0)
        uniform int uKeyOutputInvert;

        out vec4 fragColor;

        const vec3 REC709_LUMA = vec3(0.2126, 0.7152, 0.0722);

        float calcLuma(vec3 c) {
            return dot(c, REC709_LUMA);
        }

        float applyPrimary1D(float x, float lift, float gammaWheel, float gain) {
            float v = x * gain + lift * (1.0 - x);
            if (abs(gammaWheel) > 1e-4 && v > 0.0) {
                float e = 1.0 / max(1.0 + gammaWheel, 0.08);
                v = pow(v, e);
            }
            return v;
        }

        vec3 rgbToHslDeg(vec3 c) {
            vec3 cl = clamp(c, 0.0, 1.0);
            float maxC = max(max(cl.r, cl.g), cl.b);
            float minC = min(min(cl.r, cl.g), cl.b);
            float d = maxC - minC;
            float l = 0.5 * (maxC + minC);
            if (d < 1e-5) return vec3(0.0, 0.0, l);
            float s = d / max(1.0 - abs(2.0 * l - 1.0), 1e-4);
            float h = 0.0;
            if (maxC == cl.r) {
                h = 60.0 * mod((cl.g - cl.b) / d, 6.0);
            } else if (maxC == cl.g) {
                h = 60.0 * (((cl.b - cl.r) / d) + 2.0);
            } else {
                h = 60.0 * (((cl.r - cl.g) / d) + 4.0);
            }
            if (h < 0.0) h += 360.0;
            return vec3(h, clamp(s, 0.0, 1.0), l);
        }

        float angDistDeg(float a, float b) {
            float d = abs(mod(a - b, 360.0));
            return (d > 180.0) ? (360.0 - d) : d;
        }

        vec3 rotateHueSatYCbCr(vec3 rgb, float angleRad, float satMult) {
            float y = calcLuma(rgb);
            float cb = (rgb.b - y) / 1.8556;
            float cr = (rgb.r - y) / 1.5748;
            float ch = cos(angleRad);
            float sh = sin(angleRad);
            float cb2 = (cb * ch - cr * sh) * satMult;
            float cr2 = (cb * sh + cr * ch) * satMult;
            float r = y + 1.5748 * cr2;
            float b = y + 1.8556 * cb2;
            float g = (y - REC709_LUMA.r * r - REC709_LUMA.b * b) / REC709_LUMA.g;
            return vec3(r, g, b);
        }

        // Exact 4-vertex Tetrahedral 3D LUT lookup on sampler3D
        vec3 sampleLutTetrahedral(vec3 rgb) {
            vec3 span = max(uLutDomainMax - uLutDomainMin, vec3(1e-6));
            vec3 norm = clamp((rgb - uLutDomainMin) / span, 0.0, 1.0);
            int maxIdx = max(uLutSize - 1, 1);
            vec3 s = norm * float(maxIdx);
            ivec3 p0 = clamp(ivec3(floor(s)), ivec3(0), ivec3(maxIdx));
            ivec3 p1 = min(p0 + ivec3(1), ivec3(maxIdx));
            vec3 f = clamp(s - vec3(p0), 0.0, 1.0);

            vec3 c000 = texelFetch(uLut3D, p0, 0).rgb;
            vec3 c111 = texelFetch(uLut3D, p1, 0).rgb;

            if (f.r >= f.g && f.g >= f.b) {
                vec3 c100 = texelFetch(uLut3D, ivec3(p1.r, p0.g, p0.b), 0).rgb;
                vec3 c110 = texelFetch(uLut3D, ivec3(p1.r, p1.g, p0.b), 0).rgb;
                return c000 + f.r * (c100 - c000) + f.g * (c110 - c100) + f.b * (c111 - c110);
            } else if (f.r >= f.b && f.b >= f.g) {
                vec3 c100 = texelFetch(uLut3D, ivec3(p1.r, p0.g, p0.b), 0).rgb;
                vec3 c101 = texelFetch(uLut3D, ivec3(p1.r, p0.g, p1.b), 0).rgb;
                return c000 + f.r * (c100 - c000) + f.b * (c101 - c100) + f.g * (c111 - c101);
            } else if (f.b >= f.r && f.r >= f.g) {
                vec3 c001 = texelFetch(uLut3D, ivec3(p0.r, p0.g, p1.b), 0).rgb;
                vec3 c101 = texelFetch(uLut3D, ivec3(p1.r, p0.g, p1.b), 0).rgb;
                return c000 + f.b * (c001 - c000) + f.r * (c101 - c001) + f.g * (c111 - c101);
            } else if (f.g >= f.r && f.r >= f.b) {
                vec3 c010 = texelFetch(uLut3D, ivec3(p0.r, p1.g, p0.b), 0).rgb;
                vec3 c110 = texelFetch(uLut3D, ivec3(p1.r, p1.g, p0.b), 0).rgb;
                return c000 + f.g * (c010 - c000) + f.r * (c110 - c010) + f.b * (c111 - c110);
            } else if (f.g >= f.b && f.b >= f.r) {
                vec3 c010 = texelFetch(uLut3D, ivec3(p0.r, p1.g, p0.b), 0).rgb;
                vec3 c011 = texelFetch(uLut3D, ivec3(p0.r, p1.g, p1.b), 0).rgb;
                return c000 + f.g * (c010 - c000) + f.b * (c011 - c010) + f.r * (c111 - c011);
            } else {
                vec3 c001 = texelFetch(uLut3D, ivec3(p0.r, p0.g, p1.b), 0).rgb;
                vec3 c011 = texelFetch(uLut3D, ivec3(p0.r, p1.g, p1.b), 0).rgb;
                return c000 + f.b * (c001 - c000) + f.g * (c011 - c001) + f.r * (c111 - c011);
            }
        }

        void accumSlice(float hueDeg, float centerDeg, float halfWidth, float gate, vec3 paddle, inout float dAcc, inout float sAcc, inout float hAcc) {
            float dist = angDistDeg(hueDeg, centerDeg);
            if (dist < halfWidth) {
                float w = 0.5 * (1.0 + cos((dist / halfWidth) * 3.14159265)) * gate;
                dAcc += paddle.x * w;
                sAcc += paddle.y * w;
                hAcc += paddle.z * 30.0 * w;
            }
        }

        float applySoftClip1D(float vIn, float rawLow, float rawHigh, float lowSoft, float highSoft) {
            float v = vIn;
            float lo = (rawLow > 1.0) ? clamp(rawLow / 100.0, 0.0, 0.9) : clamp(rawLow, 0.0, 0.9);
            float hi = (rawHigh > 1.0) ? clamp(rawHigh / 100.0, 0.0, 0.9) : clamp(rawHigh, 0.0, 0.9);
            float lSoft = clamp(lowSoft, 0.05, 4.0);
            float hSoft = clamp(highSoft, 0.05, 4.0);
            if (lo > 1e-4) {
                float fl = lo * 0.35;
                float kneeTop = max(fl + (lo - fl) * lSoft, fl + 1e-4);
                if (v < kneeTop) {
                    float t = max((kneeTop - v) / max(kneeTop - fl, 1e-4), 0.0);
                    v = fl + (kneeTop - fl) * exp(-t * 1.5);
                }
                v = max(v, fl);
            }
            if (hi > 1e-4) {
                float ceilVal = max(1.0 - hi * 0.25, 0.1);
                float kneeStart = clamp(ceilVal - hi * 0.45 * hSoft, 0.02, ceilVal - 1e-4);
                if (v > kneeStart) {
                    float room = max(ceilVal - kneeStart, 1e-4);
                    float excess = v - kneeStart;
                    v = kneeStart + room * (1.0 - exp(-excess / room));
                }
                v = min(v, ceilVal);
            }
            return v;
        }

        vec3 gradeSingleTap(vec3 cIn, vec2 uv) {
            vec3 c = cIn;

            // Step 3: Spatial NR + Step 10: Midtone Detail local neighborhood
            if (uSpatialNr.x > 0.01 || uSpatialNr.y > 0.01 || abs(uMidtoneDetail) > 0.01) {
                vec3 nN = texture(uSourceTex, uv + vec2(0.0, -uTexelSize.y)).rgb;
                vec3 nS = texture(uSourceTex, uv + vec2(0.0,  uTexelSize.y)).rgb;
                vec3 nW = texture(uSourceTex, uv + vec2(-uTexelSize.x, 0.0)).rgb;
                vec3 nE = texture(uSourceTex, uv + vec2( uTexelSize.x, 0.0)).rgb;
                vec3 localAvg = (c * 2.0 + nN + nS + nW + nE) / 6.0;
                if (uSpatialNr.x > 0.01 || uSpatialNr.y > 0.01) {
                    float nrMix = clamp(max(uSpatialNr.x, uSpatialNr.y) / 100.0, 0.0, 1.0);
                    float edge = exp(-dot(c - localAvg, c - localAvg) * 18.0);
                    c = mix(c, localAvg, nrMix * edge);
                }
                if (abs(uMidtoneDetail) > 0.01) {
                    float y = clamp(calcLuma(c), 0.0, 1.0);
                    float hf = y - calcLuma(localAvg);
                    float midMask = 4.0 * y * (1.0 - y) * exp(-(hf * hf) / 0.045);
                    c += vec3((uMidtoneDetail / 100.0) * 1.25 * hf * midMask);
                }
            }

            // Step 9: Shadow & Highlight Recovery
            if (abs(uShadowsHighlights.x) > 0.01 || abs(uShadowsHighlights.y) > 0.01) {
                float lum = clamp(calcLuma(c), 0.0, 1.0);
                float sw = (1.0 - lum) * (1.0 - lum);
                float hw = lum * lum;
                c += vec3((uShadowsHighlights.x / 100.0) * 0.45 * sw + (uShadowsHighlights.y / 100.0) * 0.45 * hw);
            }

            // Step 11: Color Boost
            if (abs(uColorBoost) > 0.01) {
                float lum = calcLuma(c);
                float ch = clamp(max(max(c.r, c.g), c.b) - min(min(c.r, c.g), c.b), 0.0, 1.0);
                float vib = (1.0 - ch) * (1.0 - 0.5 * ch);
                float bst = max(1.0 + (uColorBoost / 100.0) * vib, 0.0);
                c = lum + (c - lum) * bst;
            }

            // Step 12: Temp / Tint
            if (abs(uTempTint.x) > 0.01 || abs(uTempTint.y) > 0.01) {
                float tN = clamp(uTempTint.x / 4000.0, -2.0, 2.0);
                float mN = clamp(uTempTint.y / 150.0, -2.0, 2.0);
                c *= max(vec3(
                    1.0 + 0.32 * tN + 0.14 * mN,
                    1.0 - 0.04 * tN - 0.24 * mN,
                    1.0 - 0.34 * tN + 0.14 * mN
                ), vec3(0.05));
            }

            // Step 13: HDR Global + 6 Photometric EV Zones (Black, Dark, Shadow, Light, Highlight, Specular)
            if (abs(uHdrGlobalExp) > 1e-4 || length(uHdrZonesA) > 1e-4 || abs(uHdrDarkExp) > 1e-4 ||
                abs(uHdrSpecularExp) > 1e-4 || abs(uHdrContrastPivotBlack.x - 1.0) > 1e-4 || abs(uHdrContrastPivotBlack.z) > 1e-4) {
                vec3 cLin = sign(c) * pow(max(abs(c), vec3(0.0)), vec3(2.4));
                float linY = max(1e-6, calcLuma(max(cLin, vec3(0.0))));
                float ev = clamp(log2(linY / 0.18), -10.0, 10.0);
                float wBlack = 1.0 - smoothstep(-4.6, -2.8, ev);
                float wDark = 1.0 - smoothstep(-2.1, -0.3, ev);
                float wShadow = 1.0 - smoothstep(0.34, 2.32, ev);
                float wLight = smoothstep(-2.32, -0.34, ev);
                float wHigh = smoothstep(0.3, 2.1, ev);
                float wSpec = smoothstep(2.8, 4.6, ev);
                float totalEv = uHdrGlobalExp
                    + uHdrZonesA.x * wBlack
                    + uHdrDarkExp * wDark
                    + uHdrZonesA.y * wShadow
                    + uHdrZonesA.z * wLight
                    + uHdrZonesA.w * wHigh
                    + uHdrSpecularExp * wSpec;
                cLin *= exp2(totalEv);
                if (abs(uHdrContrastPivotBlack.x - 1.0) > 1e-4) {
                    float pivotLin = 0.18 * exp2(uHdrContrastPivotBlack.y);
                    cLin = vec3(pivotLin) + (cLin - vec3(pivotLin)) * uHdrContrastPivotBlack.x;
                }
                c = sign(cLin) * pow(max(abs(cLin), vec3(0.0)), vec3(1.0 / 2.4));
                float blkOff = clamp(uHdrContrastPivotBlack.z, -0.2, 0.5);
                if (abs(blkOff) > 1e-4) {
                    c = vec3(blkOff) + max(c - vec3(blkOff), vec3(0.0));
                }
            }

            // Step 14: Lift / Gamma / Gain + YRGB Lum Mix
            float yIn = calcLuma(c);
            vec3 rgbP = vec3(
                applyPrimary1D(c.r, uLiftYRGB.y + uLiftYRGB.x, uGammaYRGB.y + uGammaYRGB.x, uGainYRGB.y * uGainYRGB.x),
                applyPrimary1D(c.g, uLiftYRGB.z + uLiftYRGB.x, uGammaYRGB.z + uGammaYRGB.x, uGainYRGB.z * uGainYRGB.x),
                applyPrimary1D(c.b, uLiftYRGB.w + uLiftYRGB.x, uGammaYRGB.w + uGammaYRGB.x, uGainYRGB.w * uGainYRGB.x)
            );
            float lumMixFrac = clamp(uLumMix / 100.0, 0.0, 1.0);
            if (lumMixFrac > 1e-4) {
                float yTarget = applyPrimary1D(yIn, uLiftYRGB.x, uGammaYRGB.x, uGainYRGB.x);
                float yRgb = calcLuma(rgbP);
                c = rgbP + vec3((yTarget - yRgb) * lumMixFrac);
            } else {
                c = rgbP;
            }

            // Step 15: Contrast & Pivot (0.435 unity)
            c = vec3(uContrastPivot.y) + (c - vec3(uContrastPivot.y)) * uContrastPivot.x;

            // Step 17: Log Controls + Offset (25.0 unity, ignores Lum Mix!)
            c += (uOffsetRGB - vec3(25.0)) * 0.01;
            if (length(uLogShadow) > 1e-4 || length(uLogMidtone) > 1e-4 || length(uLogHighlight) > 1e-4) {
                float lum = clamp(calcLuma(c), 0.0, 1.0);
                float lo = min(uLogRanges.x, uLogRanges.y);
                float hi = max(uLogRanges.x, uLogRanges.y);
                float wS = 1.0 - smoothstep(lo - 0.08, lo + 0.08, lum);
                float wH = smoothstep(hi - 0.08, hi + 0.08, lum);
                float wM = max(1.0 - wS - wH, 0.0);
                c += uLogShadow * wS + uLogMidtone * wM + uLogHighlight * wH;
            }

            // Step 18: Hue & Saturation (50.0 unity)
            if (abs(uHueSat.x - 50.0) > 1e-3 || abs(uHueSat.y - 50.0) > 1e-3) {
                float hRad = ((uHueSat.x - 50.0) / 50.0) * 3.14159265;
                float sMult = max(uHueSat.y / 50.0, 0.0);
                c = rotateHueSatYCbCr(c, hRad, sMult);
            }

            // Step 19: 3D LUT (Tetrahedral)
            if (uHasLut3D == 1) {
                c = sampleLutTetrahedral(c);
            }

            // Step 21: ColorSlice (Center + 7 subtractive density paddles) + Warper
            if (abs(uColorSliceGlobal.x) > 1e-4) {
                float csExp = exp2(-uColorSliceGlobal.x * 0.5);
                c = vec3(
                    (c.r > 0.0) ? pow(c.r, csExp) : c.r,
                    (c.g > 0.0) ? pow(c.g, csExp) : c.g,
                    (c.b > 0.0) ? pow(c.b, csExp) : c.b
                );
            }
            vec3 hsl = rgbToHslDeg(c);
            float chGate = smoothstep(0.02, 0.22, clamp(max(max(c.r, c.g), c.b) - min(min(c.r, c.g), c.b), 0.0, 1.0));
            float dAcc = 0.0;
            float sAcc = uColorSliceGlobal.y;
            float hAcc = 0.0;
            accumSlice(hsl.x, 0.0,   45.0, chGate, uSliceRed,     dAcc, sAcc, hAcc);
            accumSlice(hsl.x, 24.0,  30.0, chGate, uSliceSkin,    dAcc, sAcc, hAcc);
            accumSlice(hsl.x, 60.0,  45.0, chGate, uSliceYellow,  dAcc, sAcc, hAcc);
            accumSlice(hsl.x, 120.0, 55.0, chGate, uSliceGreen,   dAcc, sAcc, hAcc);
            accumSlice(hsl.x, 180.0, 55.0, chGate, uSliceCyan,    dAcc, sAcc, hAcc);
            accumSlice(hsl.x, 240.0, 55.0, chGate, uSliceBlue,    dAcc, sAcc, hAcc);
            accumSlice(hsl.x, 300.0, 55.0, chGate, uSliceMagenta, dAcc, sAcc, hAcc);
            if (abs(dAcc) > 1e-4 || abs(sAcc) > 1e-4 || abs(hAcc) > 1e-4) {
                float densMult = exp2(-dAcc * 0.85) * max(1.0 - 0.22 * max(sAcc, 0.0) * chGate, 0.2);
                c *= densMult;
                c = rotateHueSatYCbCr(c, radians(hAcc), max(1.0 + sAcc + 0.25 * max(dAcc, 0.0), 0.0));
            }
            if (abs(uWarper.x) > 1e-3 || abs(uWarper.y - 1.0) > 1e-3) {
                c = rotateHueSatYCbCr(c, radians(uWarper.x), max(uWarper.y, 0.0));
            }

            // Step 22: RGB Mixer
            if (uRgbMonochrome == 1) {
                float mono = calcLuma(c);
                c = vec3(mono);
            } else {
                c = uRgbMixer * c;
            }

            // Step 23: Soft Clip (Exponential Soft Knee)
            if (uSoftClip.x > 1e-4 || uSoftClip.y > 1e-4) {
                c = vec3(
                    applySoftClip1D(c.r, uSoftClip.x, uSoftClip.y, uSoftClipSoftness.x, uSoftClipSoftness.y),
                    applySoftClip1D(c.g, uSoftClip.x, uSoftClip.y, uSoftClipSoftness.x, uSoftClipSoftness.y),
                    applySoftClip1D(c.b, uSoftClip.x, uSoftClip.y, uSoftClipSoftness.x, uSoftClipSoftness.y)
                );
            }

            return c;
        }

        void main() {
            vec4 rawSample = texture(uSourceTex, vRawUv);
            if (uBypassGrade == 1) {
                fragColor = rawSample;
                return;
            }

            bool inBounds = vSizedUv.x >= 0.0 && vSizedUv.x <= 1.0 && vSizedUv.y >= 0.0 && vSizedUv.y <= 1.0;
            vec3 baseSized = inBounds ? texture(uSourceTex, vSizedUv).rgb : vec3(0.0);

            // Step 24: Blur / Sharpen (0.50 = UNITY! <0.50 sharpens, >0.50 blurs)
            if (inBounds && abs(uBlurRadius - 0.50) > 1e-3) {
                float spread = max(abs(uBlurRadius - 0.50) * 6.0, 1.0);
                vec2 off = uTexelSize * spread;
                vec3 blurAcc = (
                    texture(uSourceTex, vSizedUv + vec2(-off.x, -off.y)).rgb +
                    texture(uSourceTex, vSizedUv + vec2( 0.0,   -off.y)).rgb * 2.0 +
                    texture(uSourceTex, vSizedUv + vec2( off.x, -off.y)).rgb +
                    texture(uSourceTex, vSizedUv + vec2(-off.x,  0.0  )).rgb * 2.0 +
                    baseSized * 4.0 +
                    texture(uSourceTex, vSizedUv + vec2( off.x,  0.0  )).rgb * 2.0 +
                    texture(uSourceTex, vSizedUv + vec2(-off.x,  off.y)).rgb +
                    texture(uSourceTex, vSizedUv + vec2( 0.0,    off.y)).rgb * 2.0 +
                    texture(uSourceTex, vSizedUv + vec2( off.x,  off.y)).rgb
                ) / 16.0;

                if (uBlurRadius < 0.50) {
                    float shAmt = clamp((0.50 - uBlurRadius) / 0.50, 0.0, 3.0) * 1.6;
                    baseSized = baseSized + shAmt * (baseSized - blurAcc);
                } else {
                    float blMix = clamp((uBlurRadius - 0.50) * 2.0, 0.0, 1.0);
                    baseSized = mix(baseSized, blurAcc, blMix);
                }
            }

            vec3 graded = inBounds ? gradeSingleTap(baseSized, vSizedUv) : vec3(0.0);

            // Step 26: HSL Qualifier + PowerWindow + Key Output Gain/Offset/Invert
            float matte = 1.0;
            if (uQualEnabled == 1) {
                vec3 hsl = rgbToHslDeg(rawSample.rgb);
                float dH = angDistDeg(hsl.x, uQualHue.x);
                float mH = 1.0 - smoothstep(uQualHue.y * 0.5, uQualHue.y * 0.5 + max(uQualHue.z, 0.5), dH);
                float satPct = hsl.y * 100.0;
                float mS = smoothstep(uQualSat.x - uQualSat.z, uQualSat.x, satPct)
                         * (1.0 - smoothstep(uQualSat.y, uQualSat.y + uQualSat.z, satPct));
                float lumPct = clamp(calcLuma(rawSample.rgb), 0.0, 1.0) * 100.0;
                float mL = smoothstep(uQualLum.x - uQualLum.z, uQualLum.x, lumPct)
                         * (1.0 - smoothstep(uQualLum.y, uQualLum.y + uQualLum.z, lumPct));
                float qm = clamp(mH * mS * mL, 0.0, 1.0);
                if (uQualInvert == 1) qm = 1.0 - qm;
                matte *= qm;
            }

            if (uWinEnabled == 1) {
                vec2 d = vRawUv - uWinCenter;
                float safeAsp = max(uViewportAspect, 0.01);
                float cw = cos(uWinRotateRad);
                float sw = sin(uWinRotateRad);
                vec2 rotNorm = vec2(d.x * cw - (d.y / safeAsp) * sw, (d.x * safeAsp) * sw + d.y * cw);
                vec2 loc = rotNorm / max(uWinRadius, vec2(0.005));
                float wm;
                if (uWinShape == 3) {
                    float proj = loc.x * 0.5 + 0.5;
                    wm = 1.0 - smoothstep(0.5 - uWinSoftness * 2.0, 0.5 + uWinSoftness * 2.0, proj);
                } else {
                    float dist = (uWinShape == 1) ? length(loc) : max(abs(loc.x), abs(loc.y));
                    wm = 1.0 - smoothstep(1.0 - uWinSoftness, 1.0 + uWinSoftness, dist);
                }
                if (uWinInvert == 1) wm = 1.0 - wm;
                wm = mix(1.0, wm, uWinOpacity);
                matte *= clamp(wm, 0.0, 1.0);
            }

            float rawFinalKey = matte * uKeyGainOffset.x + uKeyGainOffset.y;
            if (uKeyOutputInvert == 1) rawFinalKey = 1.0 - rawFinalKey;
            float finalKey = clamp(rawFinalKey, 0.0, 1.0);
            vec3 outRgb = clamp(mix(rawSample.rgb, graded, finalKey), 0.0, 1.0);
            fragColor = vec4(outRgb, rawSample.a);
        }
    """.trimIndent()

    /**
     * Compiles a single OpenGL ES 3.0 shader stage (`GL_VERTEX_SHADER` or `GL_FRAGMENT_SHADER`),
     * throwing an [IllegalStateException] with the driver info log on syntax/link failure.
     *
     * 単一の OpenGL ES 3.0 シェーダーステージをコンパイルし、失敗時はドライバログ付き例外を送出します。
     */
    fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        if (shader == 0) return 0
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val info = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            throw IllegalStateException("GLES30 shader compilation failed: $info")
        }
        return shader
    }

    /**
     * Compiles and links the vertex and fragment shader stages into an executable OpenGL ES 3.0 program.
     *
     * 頂点・フラグメント両シェーダーをコンパイルおよびリンクし、実行可能な OpenGL ES 3.0 プログラムを生成します。
     */
    fun createProgram(
        vertexSource: String = VERTEX_SHADER_ES30,
        fragmentSource: String = FRAGMENT_SHADER_ES30
    ): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)

        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val info = GLES30.glGetProgramInfoLog(program)
            GLES30.glDeleteProgram(program)
            throw IllegalStateException("GLES30 program link failed: $info")
        }
        return program
    }
}

/**
 * Hardware OpenGL ES 3.0 `GLSurfaceView.Renderer` executing the 26-step Scene-Referred YRGB Color Node
 * and `GL_TEXTURE_3D` Tetrahedral 3D LUT pipeline on Google Book OS GPUs.
 *
 * Thread-safe staging (`synchronized(lock)`) decouples Compose UI / decoder threads ([updateSourceFrame],
 * [updateColorNode], [updateLut3D]) from the EGL rendering thread ([onSurfaceCreated], [onDrawFrame]).
 *
 * 26ステップのシーンリファードYRGBカラーノードと `GL_TEXTURE_3D` (`GL_RGB16F`) テトラヘドラル3D LUTパイプラインを
 * GPU上で駆動する OpenGL ES 3.0 `GLSurfaceView.Renderer` 実装。
 * スレッドセーフなステージングロックにより、UI/デコードスレッドからのフレーム・LUT更新と EGL 描画スレッドを安全に分離します。
 */
class ResolveGlColorRenderer(
    initialNode: ColorNode = ColorNode(id = "node_01", nodeNumber = 1),
    initialLut: CubeLut3D? = null
) : GLSurfaceView.Renderer {

    private val lock = Any()

    @Volatile
    private var activeNode: ColorNode = initialNode

    @Volatile
    private var bypassGrade: Boolean = false

    private var pendingPixels: IntArray? = null
    private var pendingWidth: Int = 0
    private var pendingHeight: Int = 0
    private var frameDirty: Boolean = false

    private var pendingLut: CubeLut3D? = initialLut
    private var lutDirty: Boolean = initialLut != null

    private var programId: Int = 0
    private var sourceTexId: Int = 0
    private var lutTexId: Int = 0
    private var activeLutSize: Int = 0
    private var activeLutDomainMin = floatArrayOf(0f, 0f, 0f)
    private var activeLutDomainMax = floatArrayOf(1f, 1f, 1f)
    private var hasUploadedLut: Boolean = false

    private var texWidth: Int = 1
    private var texHeight: Int = 1
    private var viewportWidth: Int = 1
    private var viewportHeight: Int = 1

    // Interleaved [posX, posY, u, v] full-screen triangle strip (top-down UV for Android bitmaps)
    private val quadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(16 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(
                floatArrayOf(
                    -1f, -1f, 0f, 1f,
                     1f, -1f, 1f, 1f,
                    -1f,  1f, 0f, 0f,
                     1f,  1f, 1f, 0f
                )
            )
            position(0)
        }

    fun updateSourceFrame(argbPixels: IntArray, width: Int, height: Int) {
        synchronized(lock) {
            pendingPixels = argbPixels.copyOf()
            pendingWidth = width
            pendingHeight = height
            frameDirty = true
        }
    }

    fun updateColorNode(
        node: ColorNode,
        bypass: Boolean = false,
        customLuts: Map<String, CubeLut3D> = emptyMap()
    ) {
        activeNode = node
        bypassGrade = bypass || !node.enabled
        if (node.lutName.isBlank() && node.lutPathOrBuiltInId.isBlank()) {
            updateLut3D(null)
        } else {
            val resolved = customLuts[node.lutPathOrBuiltInId]
                ?: customLuts[node.lutName]
                ?: BuiltInLuts.find(node.lutPathOrBuiltInId)
                ?: BuiltInLuts.find(node.lutName)
            if (resolved != null) {
                updateLut3D(resolved)
            } else if (customLuts.isNotEmpty()) {
                updateLut3D(null)
            }
        }
    }

    fun updateFromNodeGraph(graph: ColorNodeGraph) {
        if (graph.bypassAllGrades || graph.nodes.isEmpty() || graph.hasDisconnectedNode()) {
            bypassGrade = true
            return
        }
        val selected = graph.nodes.firstOrNull { it.id == graph.selectedNodeId }
            ?: graph.nodes.firstOrNull()
            ?: ColorNode(id = "default", nodeNumber = 1)
        updateColorNode(selected, bypass = false)
    }

    fun updateLut3D(lut: CubeLut3D?) {
        synchronized(lock) {
            pendingLut = lut
            lutDirty = true
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.07f, 0.07f, 0.08f, 1.0f)
        runCatching {
            programId = ResolveGlColorShader.createProgram()

            val texIds = IntArray(2)
            GLES30.glGenTextures(2, texIds, 0)
            sourceTexId = texIds[0]
            lutTexId = texIds[1]

            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sourceTexId)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexId)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        }.onFailure {
            programId = 0
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        if (programId == 0) return

        uploadPendingFrameIfNeeded()
        uploadPendingLutIfNeeded()

        GLES30.glUseProgram(programId)

        val node = activeNode
        val aspect = viewportWidth.toFloat() / viewportHeight.toFloat()
        val safeTexW = texWidth.coerceAtLeast(1).toFloat()
        val safeTexH = texHeight.coerceAtLeast(1).toFloat()
        val panPx = node.nodePan * (safeTexW / 1920f)
        val tiltPx = -node.nodeTilt * (safeTexH / 1080f)
        val panNorm = panPx / safeTexW
        val tiltNorm = tiltPx / safeTexH

        // Vertex uniforms
        GLES30.glUniform1f(loc("uNodeZoom"), node.nodeZoom)
        GLES30.glUniform2f(loc("uNodeScaleXY"), node.nodeWidthScale, node.nodeHeightScale)
        GLES30.glUniform2i(loc("uNodeFlipHV"), if (node.nodeFlipH) 1 else 0, if (node.nodeFlipV) 1 else 0)
        GLES30.glUniform2f(loc("uNodePanTilt"), panNorm, tiltNorm)
        GLES30.glUniform1f(loc("uNodeRotateRad"), (node.nodeRotate * PI.toFloat()) / 180f)
        GLES30.glUniform1f(loc("uViewportAspect"), aspect)

        // Bind textures
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sourceTexId)
        GLES30.glUniform1i(loc("uSourceTex"), 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexId)
        GLES30.glUniform1i(loc("uLut3D"), 1)

        // Fragment 26-step uniforms
        GLES30.glUniform1i(loc("uBypassGrade"), if (bypassGrade) 1 else 0)
        GLES30.glUniform2f(loc("uTexelSize"), 1f / texWidth.toFloat(), 1f / texHeight.toFloat())
        GLES30.glUniform2f(loc("uSpatialNr"), node.spatialNrLuma, node.spatialNrChroma)
        GLES30.glUniform2f(loc("uShadowsHighlights"), node.shadows, node.highlights)
        GLES30.glUniform1f(loc("uMidtoneDetail"), node.midtoneDetail + node.hdrPalette.midtoneDetail)
        GLES30.glUniform1f(loc("uColorBoost"), node.colorBoost)
        GLES30.glUniform2f(loc("uTempTint"), node.temp + node.hdrPalette.temp, node.tint + node.hdrPalette.tint)

        fun effHdrExp(legacy: Float, zoneExp: Float): Float =
            if (abs(zoneExp) > 1e-5f && abs(legacy - zoneExp) <= 1e-4f) zoneExp else (legacy + zoneExp)
        val hdrP = node.hdrPalette
        GLES30.glUniform1f(loc("uHdrGlobalExp"), effHdrExp(node.hdrGlobalExp, hdrP.global.exposure))
        GLES30.glUniform4f(
            loc("uHdrZonesA"),
            effHdrExp(node.hdrBlackExp, hdrP.black.exposure),
            effHdrExp(node.hdrShadowExp, hdrP.shadow.exposure),
            effHdrExp(node.hdrLightExp, hdrP.light.exposure),
            effHdrExp(node.hdrHighlightExp, hdrP.highlight.exposure)
        )
        GLES30.glUniform1f(loc("uHdrDarkExp"), effHdrExp(node.hdrDarkExp, hdrP.dark.exposure))
        GLES30.glUniform1f(loc("uHdrSpecularExp"), effHdrExp(node.hdrSpecularExp, hdrP.specular.exposure))
        GLES30.glUniform3f(loc("uHdrContrastPivotBlack"), hdrP.contrast, hdrP.pivotEv, hdrP.blackOffset)

        GLES30.glUniform4f(loc("uLiftYRGB"), node.liftY, node.liftR, node.liftG, node.liftB)
        GLES30.glUniform4f(loc("uGammaYRGB"), node.gammaY, node.gammaR, node.gammaG, node.gammaB)
        GLES30.glUniform4f(loc("uGainYRGB"), node.gainY, node.gainR, node.gainG, node.gainB)
        GLES30.glUniform1f(loc("uLumMix"), node.lumMix)
        GLES30.glUniform2f(loc("uContrastPivot"), node.contrast, node.pivot)

        GLES30.glUniform3f(loc("uOffsetRGB"), node.offsetR, node.offsetG, node.offsetB)
        GLES30.glUniform3f(loc("uLogShadow"), node.logShadowR, node.logShadowG, node.logShadowB)
        GLES30.glUniform3f(loc("uLogMidtone"), node.logMidtoneR, node.logMidtoneG, node.logMidtoneB)
        GLES30.glUniform3f(loc("uLogHighlight"), node.logHighlightR, node.logHighlightG, node.logHighlightB)
        GLES30.glUniform2f(loc("uLogRanges"), node.logLowRange, node.logHighRange)

        GLES30.glUniform2f(loc("uHueSat"), node.hue, node.saturation)

        val nodeHasLutRef = node.lutName.isNotBlank() || node.lutPathOrBuiltInId.isNotBlank()
        GLES30.glUniform1i(loc("uHasLut3D"), if (hasUploadedLut && nodeHasLutRef) 1 else 0)
        GLES30.glUniform1i(loc("uLutSize"), activeLutSize.coerceAtLeast(2))
        GLES30.glUniform3f(loc("uLutDomainMin"), activeLutDomainMin[0], activeLutDomainMin[1], activeLutDomainMin[2])
        GLES30.glUniform3f(loc("uLutDomainMax"), activeLutDomainMax[0], activeLutDomainMax[1], activeLutDomainMax[2])

        val cs = node.colorSlice
        GLES30.glUniform2f(loc("uColorSliceGlobal"), cs.center, cs.globalSat)
        GLES30.glUniform3f(loc("uSliceRed"), cs.red.density, cs.red.saturation, cs.red.hueShift)
        GLES30.glUniform3f(loc("uSliceSkin"), cs.skin.density, cs.skin.saturation, cs.skin.hueShift)
        GLES30.glUniform3f(loc("uSliceYellow"), cs.yellow.density, cs.yellow.saturation, cs.yellow.hueShift)
        GLES30.glUniform3f(loc("uSliceGreen"), cs.green.density, cs.green.saturation, cs.green.hueShift)
        GLES30.glUniform3f(loc("uSliceCyan"), cs.cyan.density, cs.cyan.saturation, cs.cyan.hueShift)
        GLES30.glUniform3f(loc("uSliceBlue"), cs.blue.density, cs.blue.saturation, cs.blue.hueShift)
        GLES30.glUniform3f(loc("uSliceMagenta"), cs.magenta.density, cs.magenta.saturation, cs.magenta.hueShift)
        GLES30.glUniform2f(loc("uWarper"), node.warperHueShift, node.warperChromaScale)

        // Column-major 3x3 RGB Mixer matrix (normalized per row if Preserve Luminance enabled)
        val mtx = buildColumnMajorRgbMatrix(node)
        GLES30.glUniformMatrix3fv(loc("uRgbMixer"), 1, false, mtx, 0)
        GLES30.glUniform1i(loc("uRgbMonochrome"), if (node.rgbMonochrome) 1 else 0)
        GLES30.glUniform1i(loc("uRgbPreserveLuma"), if (node.rgbPreserveLuminance) 1 else 0)

        GLES30.glUniform2f(loc("uSoftClip"), node.softClipLow, node.softClipHigh)
        GLES30.glUniform2f(loc("uSoftClipSoftness"), node.softClipLowSoft, node.softClipHighSoft)
        GLES30.glUniform1f(loc("uBlurRadius"), node.blurRadius)

        val q = node.qualifier
        GLES30.glUniform1i(loc("uQualEnabled"), if (q.enabled) 1 else 0)
        GLES30.glUniform3f(loc("uQualHue"), q.hueCenter, q.hueWidth, q.hueSoftness)
        GLES30.glUniform3f(loc("uQualSat"), q.satLow, q.satHigh, q.satSoftness)
        GLES30.glUniform3f(loc("uQualLum"), q.lumLow, q.lumHigh, q.lumSoftness)
        GLES30.glUniform1i(loc("uQualInvert"), if (q.invert) 1 else 0)

        val pw = node.powerWindow
        val shapeCode = when (pw.shape) {
            PowerWindowShape.LINEAR -> 0
            PowerWindowShape.CIRCLE -> 1
            PowerWindowShape.POLYGON, PowerWindowShape.CURVE -> 2
            PowerWindowShape.GRADIENT -> 3
        }
        val winPanOff = pw.pan / 100f
        val winTiltOff = -pw.tilt / 100f
        val winAspectMod = (pw.aspect / 50f).coerceIn(0.1f, 4f)
        val winCosPitch = kotlin.math.cos((pw.pitch * PI.toFloat()) / 180f).coerceAtLeast(0.15f)
        val winCosYaw = kotlin.math.cos((pw.yaw * PI.toFloat()) / 180f).coerceAtLeast(0.15f)
        val effSoft = if (pw.outsideSoftness >= 0f) pw.outsideSoftness else pw.softness
        GLES30.glUniform1i(loc("uWinEnabled"), if (pw.enabled) 1 else 0)
        GLES30.glUniform1i(loc("uWinShape"), shapeCode)
        GLES30.glUniform2f(loc("uWinCenter"), pw.centerX + winPanOff, pw.centerY + winTiltOff)
        GLES30.glUniform2f(loc("uWinRadius"), (pw.sizeX * winAspectMod * winCosYaw).coerceAtLeast(0.005f), (pw.sizeY * winCosPitch).coerceAtLeast(0.005f))
        GLES30.glUniform1f(loc("uWinRotateRad"), (-pw.rotate * PI.toFloat()) / 180f)
        GLES30.glUniform1f(loc("uWinSoftness"), (effSoft / 100f).coerceAtLeast(0.002f))
        GLES30.glUniform1f(loc("uWinOpacity"), (pw.opacity / 100f).coerceIn(0f, 1f))
        GLES30.glUniform1i(loc("uWinInvert"), if (pw.invert) 1 else 0)
        GLES30.glUniform2f(loc("uKeyGainOffset"), node.keyOutputGain, node.keyOutputOffset)
        GLES30.glUniform1i(loc("uKeyOutputInvert"), if (node.keyOutputInvert) 1 else 0)

        // Draw quad
        quadBuffer.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)
        quadBuffer.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadBuffer)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }

    /**
     * Uploads a swizzled `ARGB_8888 -> GL_RGBA8` source frame texture on the GL thread when dirty.
     *
     * ダーティフラグが立っている場合、GLスレッド上で `ARGB_8888` ピクセル配列を `GL_RGBA8` 2Dテクスチャへ転送します。
     */
    private fun uploadPendingFrameIfNeeded() {
        val pixels: IntArray
        val w: Int
        val h: Int
        synchronized(lock) {
            val captured = pendingPixels
            if (!frameDirty || captured == null || pendingWidth <= 0 || pendingHeight <= 0) return
            pixels = captured
            w = pendingWidth
            h = pendingHeight
            frameDirty = false
        }

        val count = minOf(pixels.size, w * h)
        val rgbaBytes = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until count) {
            val argb = pixels[i]
            rgbaBytes.put(((argb ushr 16) and 0xFF).toByte()) // R
            rgbaBytes.put(((argb ushr 8) and 0xFF).toByte())  // G
            rgbaBytes.put((argb and 0xFF).toByte())           // B
            rgbaBytes.put(((argb ushr 24) and 0xFF).toByte()) // A
        }
        rgbaBytes.position(0)

        texWidth = w
        texHeight = h
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, sourceTexId)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_RGBA8,
            w,
            h,
            0,
            GLES30.GL_RGBA,
            GLES30.GL_UNSIGNED_BYTE,
            rgbaBytes
        )
    }

    /**
     * Uploads a 32-bit float [CubeLut3D] lattice into a hardware `GL_RGB16F` 3D texture (`GL_TEXTURE_3D`).
     *
     * 32bit浮動小数点の [CubeLut3D] 格子データをハードウェア `GL_RGB16F` 3Dテクスチャ (`GL_TEXTURE_3D`) にアップロードします。
     */
    private fun uploadPendingLutIfNeeded() {
        val lut: CubeLut3D?
        synchronized(lock) {
            if (!lutDirty) return
            lut = pendingLut
            lutDirty = false
        }

        if (lut == null || lut.size < 2 || lut.tableRgb.size < lut.size * lut.size * lut.size * 3) {
            hasUploadedLut = false
            activeLutSize = 0
            return
        }

        runCatching {
            val n = lut.size
            val floatBuf = ByteBuffer
                .allocateDirect(lut.tableRgb.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(lut.tableRgb)
                    position(0)
                }

            GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTexId)
            // Core OpenGL ES 3.0 filterable half-float 3D LUT upload from 32-bit float table
            GLES30.glTexImage3D(
                GLES30.GL_TEXTURE_3D,
                0,
                GLES30.GL_RGB16F,
                n,
                n,
                n,
                0,
                GLES30.GL_RGB,
                GLES30.GL_FLOAT,
                floatBuf
            )
            activeLutSize = n
            activeLutDomainMin = lut.domainMin.copyOf()
            activeLutDomainMax = lut.domainMax.copyOf()
            hasUploadedLut = true
        }.onFailure {
            hasUploadedLut = false
            activeLutSize = 0
        }
    }

    /**
     * Builds the column-major 3x3 RGB Mixer matrix expected by GLSL `uniform mat3 uRgbMixer`,
     * normalizing each output row to sum to `1.0` when `rgbPreserveLuminance` is active.
     *
     * GLSL の列優先 `mat3 uRgbMixer` に対応する 3x3 RGBミキサー行列を構築します。
     * 「輝度を維持 (`rgbPreserveLuminance`)」が有効な場合は各出力行の係数和が `1.0` になるよう正規化します。
     */
    private fun buildColumnMajorRgbMatrix(node: ColorNode): FloatArray {
        var rr = node.rgbOutRR; var rg = node.rgbOutRG; var rb = node.rgbOutRB
        var gr = node.rgbOutGR; var gg = node.rgbOutGG; var gb = node.rgbOutGB
        var br = node.rgbOutBR; var bg = node.rgbOutBG; var bb = node.rgbOutBB
        if (node.rgbPreserveLuminance) {
            val sr = rr + rg + rb
            if (abs(sr) > 1e-5f) { rr /= sr; rg /= sr; rb /= sr }
            val sg = gr + gg + gb
            if (abs(sg) > 1e-5f) { gr /= sg; gg /= sg; gb /= sg }
            val sb = br + bg + bb
            if (abs(sb) > 1e-5f) { br /= sb; bg /= sb; bb /= sb }
        }
        return floatArrayOf(
            rr, gr, br, // col 0 (multiplies in.r)
            rg, gg, bg, // col 1 (multiplies in.g)
            rb, gb, bb  // col 2 (multiplies in.b)
        )
    }

    private fun loc(name: String): Int = GLES30.glGetUniformLocation(programId, name)
}
