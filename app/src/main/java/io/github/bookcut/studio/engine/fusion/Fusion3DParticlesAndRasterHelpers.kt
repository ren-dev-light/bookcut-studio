package io.github.bookcut.studio.engine.fusion

import io.github.bookcut.studio.core.model.CurveControlPoint
import io.github.bookcut.studio.core.model.FusionComposition
import io.github.bookcut.studio.core.model.FusionNode
import io.github.bookcut.studio.core.model.FusionNodeType
import io.github.bookcut.studio.core.model.FusionPortRole
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine.Affine2D
import io.github.bookcut.studio.engine.fusion.FusionFlowEngine.FusionImage
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * VFX 3D Scene Graph, Z-Buffered Blinn-Phong Rasterizer, Particle Simulator & Shared Math Helpers (`engine/fusion`).
 *
 * Implements:
 * 1. 3D Workspace scene-graph traversal & software Z-buffer rasterizer ([eval3DWorkspaceNode]):
 *    collects `Shape3D` (UV sphere, cube, cylinder, torus, plane, and extruded voxel `Text3D` via
 *    [buildShape3DTriangles]), `ImagePlane3D` ([buildImagePlane3DTriangles]), `Merge3D`, `Camera3D`,
 *    `OpenPBR` materials, and `PointLight` / `DirectionalLight` / `AmbientLight` sources; performs
 *    near-plane clipping, barycentric rasterization with `1/z` perspective-correct UV interpolation,
 *    depth buffering, and metallic/roughness-modulated Blinn-Phong lighting.
 * 2. Deterministic frame-accurate particle simulation ([evalParticleWorkspaceNode]): integrates `pEmitter`,
 *    `pDirectionalForce`, 3D noise `pTurbulence`, planar restitution `pBounce`, radial `pKill`, and soft-falloff `pRender`.
 * 3. Shared compositor primitives: inverse `Affine2D` bilinear sampler with `Canvas`/`Wrap`/`Duplicate`/`Mirror`
 *    edge modes ([rasterizeTransform], [sampleEdgeBilinear]), `Blue Effect` & `Pink Garbage` mask blenders,
 *    sliding-window `O(1)`-per-pixel separable box blur, uniform periodic cubic B-spline subdivision,
 *    2D polygon signed-distance field ([signedDistPolygon]), Hermite curve & 3D value noise, premultiplied
 *    `ARGB <-> FusionImage` converters, and headless `5x7` bitmap glyphs.
 *
 * BookCut Studio VFX 3Dシーングラフ・Zバッファ Blinn-Phong ラスタライザ・パーティクル物理・共通ラスタライズ基盤 (`engine/fusion`)。
 * 1. `Shape3D`（球・立方体・円柱・トーラス・平面・押し出し3Dテキスト `Text3D`）・`ImagePlane3D`・`Merge3D`・`Camera3D`・
 *    3種ライト・`OpenPBR` マテリアルを収集し、重心座標と `1/z` パースペクティブ補正UV補間・Zバッファ法で描画する3Dラスタライザ。
 * 2. 任意のフレームへ決定論的にシーク可能なラグランジュ粒子積分器 (`pEmitter` / `pDirectionalForce` / `pTurbulence` / `pBounce` / `pKill` / `pRender`)。
 * 3. 4種エッジモード対応2Dアフィン双線形リサンプラー、マスク合成、スライディングウィンドウ分離型ブラー、周期3次Bスプライン細分割、
 *    多角形符号付き距離関数、3Dバリューノイズ、プリマルチプライドRGBA変換、および `5x7` ビットマップフォントを提供します。
 */

// =========================================================================
// 3D WORKSPACE SCENE GRAPH & Z-BUFFERED BLINN-PHONG RASTERIZER
// 3Dワークスペース・シーングラフ収集およびパースペクティブ補正Zバッファ Blinn-Phong ラスタライザ
// =========================================================================

internal class Tri3D(
    val x0: Float, val y0: Float, val z0: Float, val u0: Float, val v0: Float,
    val x1: Float, val y1: Float, val z1: Float, val u1: Float, val v1: Float,
    val x2: Float, val y2: Float, val z2: Float, val u2: Float, val v2: Float,
    val nx: Float, val ny: Float, val nz: Float,
    val cr: Float, val cg: Float, val cb: Float, val ca: Float,
    val roughness: Float, val metallic: Float,
    val texture: FusionImage?
)

internal class LightDesc3D(
    val kind: Int, // 0=Point, 1=Directional, 2=Ambient
    val x: Float, val y: Float, val z: Float,
    val r: Float, val g: Float, val b: Float, val intensity: Float
)

internal class CameraDesc3D(
    val tx: Float, val ty: Float, val tz: Float,
    val rxDeg: Float, val ryDeg: Float, val rzDeg: Float,
    val fovDeg: Float
)

internal fun FusionFlowEngine.eval3DWorkspaceNode(
    rootNode: FusionNode,
    composition: FusionComposition,
    nodesById: Map<String, FusionNode>,
    mediaInImage: FusionImage,
    defaultWidth: Int,
    defaultHeight: Int,
    frameIndex: Long,
    totalDurationFrames: Long,
    transitionProgress: Float?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?,
    findUpstream: (String, FusionPortRole, Long) -> FusionImage?
): FusionImage {
    val tris = ArrayList<Tri3D>(256)
    val lights = ArrayList<LightDesc3D>(8)
    var camera: CameraDesc3D? = null
    val visited = HashSet<String>()

    fun collect3D(nid: String) {
        if (!visited.add(nid)) return
        val raw = nodesById[nid] ?: return
        if (!raw.enabled) return
        val n = resolveAnimatedNode(raw, frameIndex, totalDurationFrames, transitionProgress)

        // Traverse upstream 3D pipes first
        composition.pipes.forEach { p ->
            if (p.toNodeId == nid && p.toPortRole in setOf(
                    FusionPortRole.MAGENTA_PARTICLE_3D,
                    FusionPortRole.YELLOW_PRIMARY_BG,
                    FusionPortRole.GREEN_SECONDARY_FG
                )
            ) {
                val upNode = nodesById[p.fromNodeId]
                if (upNode != null && upNode.type in setOf(
                        FusionNodeType.SHAPE_3D,
                        FusionNodeType.IMAGE_PLANE_3D,
                        FusionNodeType.MERGE_3D,
                        FusionNodeType.CAMERA_3D,
                        FusionNodeType.POINT_LIGHT_3D
                    )
                ) {
                    collect3D(p.fromNodeId)
                }
            }
        }

        val tx = (n.centerX - 0.5f) * 3.0f
        val ty = (n.centerY - 0.5f) * 2.0f
        val tz = n.extraParams["posZ"] ?: 0f
        val rx = n.extraParams["rotX"] ?: 18f
        val ry = n.extraParams["rotY"] ?: (n.angle + 25f)
        val rz = n.extraParams["rotZ"] ?: 0f
        val scale = n.size.coerceAtLeast(0.05f)

        when (n.type) {
            FusionNodeType.SHAPE_3D -> {
                // Check if an OpenPBR or 2D texture is wired to Yellow BG
                val upPipe = composition.pipes.lastOrNull {
                    it.toNodeId == nid && (it.toPortRole == FusionPortRole.YELLOW_PRIMARY_BG || it.toPortRole == FusionPortRole.GREEN_SECONDARY_FG)
                }
                val upNode = upPipe?.let { nodesById[it.fromNodeId] }
                val matNode = if (upNode?.type == FusionNodeType.OPEN_PBR) resolveAnimatedNode(upNode, frameIndex, totalDurationFrames, transitionProgress) else null
                val texImg = if (upNode != null && upNode.type !in setOf(FusionNodeType.SHAPE_3D, FusionNodeType.MERGE_3D, FusionNodeType.CAMERA_3D, FusionNodeType.POINT_LIGHT_3D, FusionNodeType.OPEN_PBR)) {
                    findUpstream(nid, upPipe.toPortRole, frameIndex)?.flattened()
                } else null

                val cr = matNode?.colorR ?: n.colorR
                val cg = matNode?.colorG ?: n.colorG
                val cb = matNode?.colorB ?: n.colorB
                val ca = (matNode?.colorA ?: n.colorA).coerceIn(0f, 1f)
                val rough = matNode?.glowStrength ?: 0.35f
                val metal = matNode?.mergeBurnIn ?: 0.1f

                val subTool = (n.extraParams["subTool"] ?: 0f).roundToInt()
                val shapeKind = if (subTool == 10) 10 else (n.extraParams["shapeType"] ?: 0f).roundToInt()
                buildShape3DTriangles(
                    out = tris,
                    shapeKind = shapeKind,
                    text = n.styledText,
                    tx = tx, ty = ty, tz = tz,
                    rxDeg = rx, ryDeg = ry, rzDeg = rz,
                    scale = scale,
                    cr = cr, cg = cg, cb = cb, ca = ca,
                    roughness = rough, metallic = metal,
                    texture = texImg
                )
            }
            FusionNodeType.IMAGE_PLANE_3D -> {
                val tex = (findUpstream(nid, FusionPortRole.YELLOW_PRIMARY_BG, frameIndex) ?: mediaInImage).flattened()
                val aspect = tex.width.toFloat() / tex.height.coerceAtLeast(1).toFloat()
                buildImagePlane3DTriangles(
                    out = tris,
                    aspect = aspect,
                    tx = tx, ty = ty, tz = tz,
                    rxDeg = n.extraParams["rotX"] ?: 0f,
                    ryDeg = n.extraParams["rotY"] ?: n.angle,
                    rzDeg = n.extraParams["rotZ"] ?: 0f,
                    scale = scale,
                    ca = n.colorA.coerceIn(0f, 1f),
                    texture = tex
                )
            }
            FusionNodeType.CAMERA_3D -> {
                camera = CameraDesc3D(
                    tx = (n.centerX - 0.5f) * 4f,
                    ty = (n.centerY - 0.5f) * 3f,
                    tz = n.extraParams["camZ"] ?: 3.2f,
                    rxDeg = n.extraParams["rotX"] ?: 0f,
                    ryDeg = n.extraParams["rotY"] ?: 0f,
                    rzDeg = n.angle,
                    fovDeg = (n.extraParams["camFov"] ?: 45f).coerceIn(15f, 120f)
                )
            }
            FusionNodeType.POINT_LIGHT_3D -> {
                val st = (n.extraParams["subTool"] ?: 0f).roundToInt()
                val kind = when (st) {
                    11 -> 1 // Directional
                    12 -> 2 // Ambient
                    else -> 0 // Point
                }
                lights.add(
                    LightDesc3D(
                        kind = kind,
                        x = if (abs(tx) < EPS && kind == 0) 1.6f else tx,
                        y = if (abs(ty) < EPS && kind == 0) 1.8f else ty,
                        z = n.extraParams["posZ"] ?: 2.4f,
                        r = n.colorR,
                        g = n.colorG,
                        b = n.colorB,
                        intensity = (n.glowStrength.takeIf { it > 0.05f } ?: 1.1f) * 1.3f
                    )
                )
            }
            else -> {}
        }
    }

    collect3D(rootNode.id)
    if (lights.isEmpty()) {
        lights.add(LightDesc3D(1, -0.55f, 0.72f, 0.85f, 1f, 0.98f, 0.94f, 1.05f))
        lights.add(LightDesc3D(2, 0f, 0f, 0f, 0.22f, 0.25f, 0.30f, 0.55f))
    }
    val cam = camera ?: CameraDesc3D(0f, 0f, 3.2f, 0f, 0f, 0f, 45f)

    val w = defaultWidth
    val h = defaultHeight
    val count = w * h
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)
    val zBuf = FloatArray(count) { Float.MAX_VALUE }

    val aspect = w.toFloat() / h.coerceAtLeast(1).toFloat()
    val f = 1f / tan((cam.fovDeg * 0.5f * PI.toFloat()) / 180f)
    val camRx = (-cam.rxDeg * PI.toFloat()) / 180f
    val camRy = (-cam.ryDeg * PI.toFloat()) / 180f
    val cosCx = cos(camRx); val sinCx = sin(camRx)
    val cosCy = cos(camRy); val sinCy = sin(camRy)

    fun worldToCam(wx: Float, wy: Float, wz: Float): FloatArray {
        val dx = wx - cam.tx
        val dy = wy - cam.ty
        val dz = wz - cam.tz
        val x1 = dx * cosCy + dz * sinCy
        val z1 = -dx * sinCy + dz * cosCy
        val y2 = dy * cosCx - z1 * sinCx
        val z2 = dy * sinCx + z1 * cosCx
        return floatArrayOf(x1, y2, z2)
    }

    for (tri in tris) {
        val c0 = worldToCam(tri.x0, tri.y0, tri.z0)
        val c1 = worldToCam(tri.x1, tri.y1, tri.z1)
        val c2 = worldToCam(tri.x2, tri.y2, tri.z2)
        // Camera looks down -Z (since cam.tz = +3.2 looking at origin z=0 -> dz = -3.2 -> depth = -c[2])
        val d0 = -c0[2]; val d1 = -c1[2]; val d2 = -c2[2]
        if (d0 <= 0.12f || d1 <= 0.12f || d2 <= 0.12f) continue

        val sx0 = (0.5f + (c0[0] * f / (d0 * aspect)) * 0.5f) * w
        val sy0 = (0.5f - (c0[1] * f / d0) * 0.5f) * h
        val sx1 = (0.5f + (c1[0] * f / (d1 * aspect)) * 0.5f) * w
        val sy1 = (0.5f - (c1[1] * f / d1) * 0.5f) * h
        val sx2 = (0.5f + (c2[0] * f / (d2 * aspect)) * 0.5f) * w
        val sy2 = (0.5f - (c2[1] * f / d2) * 0.5f) * h

        val area = (sx1 - sx0) * (sy2 - sy0) - (sy1 - sy0) * (sx2 - sx0)
        if (abs(area) < 0.25f) continue
        val invArea = 1f / area

        // Per-triangle Blinn-Phong lighting at centroid
        val cxW = (tri.x0 + tri.x1 + tri.x2) / 3f
        val cyW = (tri.y0 + tri.y1 + tri.y2) / 3f
        val czW = (tri.z0 + tri.z1 + tri.z2) / 3f
        var diffR = 0.08f; var diffG = 0.08f; var diffB = 0.09f
        var specR = 0f; var specG = 0f; var specB = 0f
        val vx = cam.tx - cxW; val vy = cam.ty - cyW; val vz = cam.tz - czW
        val vLen = sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(1e-4f)
        val vnx = vx / vLen; val vny = vy / vLen; val vnz = vz / vLen
        val shininess = (2f / (tri.roughness * tri.roughness).coerceAtLeast(0.01f)).coerceIn(4f, 128f)

        for (lt in lights) {
            when (lt.kind) {
                2 -> { // Ambient
                    diffR += lt.r * lt.intensity * 0.4f
                    diffG += lt.g * lt.intensity * 0.4f
                    diffB += lt.b * lt.intensity * 0.4f
                }
                1 -> { // Directional
                    val lLen = sqrt(lt.x * lt.x + lt.y * lt.y + lt.z * lt.z).coerceAtLeast(1e-4f)
                    val lx = lt.x / lLen; val ly = lt.y / lLen; val lz = lt.z / lLen
                    val ndotl = abs(tri.nx * lx + tri.ny * ly + tri.nz * lz)
                    diffR += lt.r * lt.intensity * ndotl
                    diffG += lt.g * lt.intensity * ndotl
                    diffB += lt.b * lt.intensity * ndotl
                    val hx = lx + vnx; val hy = ly + vny; val hz = lz + vnz
                    val hLen = sqrt(hx * hx + hy * hy + hz * hz).coerceAtLeast(1e-4f)
                    val ndoth = max(0f, abs(tri.nx * hx + tri.ny * hy + tri.nz * hz) / hLen)
                    val sp = ndoth.pow(shininess) * (0.35f + tri.metallic * 0.4f) * lt.intensity
                    specR += lt.r * sp; specG += lt.g * sp; specB += lt.b * sp
                }
                else -> { // Point
                    val dx = lt.x - cxW; val dy = lt.y - cyW; val dz = lt.z - czW
                    val dist2 = (dx * dx + dy * dy + dz * dz).coerceAtLeast(0.25f)
                    val d = sqrt(dist2)
                    val lx = dx / d; val ly = dy / d; val lz = dz / d
                    val atten = lt.intensity * (3.5f / (1f + 0.35f * dist2))
                    val ndotl = abs(tri.nx * lx + tri.ny * ly + tri.nz * lz)
                    diffR += lt.r * atten * ndotl
                    diffG += lt.g * atten * ndotl
                    diffB += lt.b * atten * ndotl
                    val hx = lx + vnx; val hy = ly + vny; val hz = lz + vnz
                    val hLen = sqrt(hx * hx + hy * hy + hz * hz).coerceAtLeast(1e-4f)
                    val ndoth = max(0f, abs(tri.nx * hx + tri.ny * hy + tri.nz * hz) / hLen)
                    val sp = ndoth.pow(shininess) * (0.35f + tri.metallic * 0.4f) * atten
                    specR += lt.r * sp; specG += lt.g * sp; specB += lt.b * sp
                }
            }
        }

        val minX = floor(min(sx0, min(sx1, sx2))).toInt().coerceIn(0, w - 1)
        val maxX = ceil(max(sx0, max(sx1, sx2))).toInt().coerceIn(0, w - 1)
        val minY = floor(min(sy0, min(sy1, sy2))).toInt().coerceIn(0, h - 1)
        val maxY = ceil(max(sy0, max(sy1, sy2))).toInt().coerceIn(0, h - 1)
        val iz0 = 1f / d0; val iz1 = 1f / d1; val iz2 = 1f / d2

        for (py in minY..maxY) {
            val pyC = py + 0.5f
            val row = py * w
            for (px in minX..maxX) {
                val pxC = px + 0.5f
                val w0 = ((sx1 - pxC) * (sy2 - pyC) - (sy1 - pyC) * (sx2 - pxC)) * invArea
                val w1 = ((sx2 - pxC) * (sy0 - pyC) - (sy2 - pyC) * (sx0 - pxC)) * invArea
                val w2 = 1f - w0 - w1
                if (w0 < -1e-4f || w1 < -1e-4f || w2 < -1e-4f) continue

                val invZ = w0 * iz0 + w1 * iz1 + w2 * iz2
                if (invZ <= 1e-6f) continue
                val depth = 1f / invZ
                val idx = row + px
                if (depth >= zBuf[idx]) continue

                var baseR = tri.cr
                var baseG = tri.cg
                var baseB = tri.cb
                var baseA = tri.ca
                val tex = tri.texture
                if (tex != null) {
                    val u = ((w0 * tri.u0 * iz0 + w1 * tri.u1 * iz1 + w2 * tri.u2 * iz2) * depth).coerceIn(0f, 1f)
                    val v = ((w0 * tri.v0 * iz0 + w1 * tri.v1 * iz1 + w2 * tri.v2 * iz2) * depth).coerceIn(0f, 1f)
                    val txPx = (u * (tex.width - 1)).roundToInt().coerceIn(0, tex.width - 1)
                    val tyPx = ((1f - v) * (tex.height - 1)).roundToInt().coerceIn(0, tex.height - 1)
                    val tIdx = tyPx * tex.width + txPx
                    val ta = tex.a[tIdx].coerceIn(0f, 1f)
                    if (ta <= 0.02f) continue
                    baseR = (tex.r[tIdx] / ta) * tri.cr
                    baseG = (tex.g[tIdx] / ta) * tri.cg
                    baseB = (tex.b[tIdx] / ta) * tri.cb
                    baseA = ta * tri.ca
                }

                zBuf[idx] = depth
                outR[idx] = (baseR * diffR + specR) * baseA
                outG[idx] = (baseG * diffG + specG) * baseA
                outB[idx] = (baseB * diffB + specB) * baseA
                outA[idx] = baseA
            }
        }
    }

    return applyGeneratorMaskAndBlend(rootNode, FusionImage(w, h, outR, outG, outB, outA), effectMask, garbageMask)
}

internal fun FusionFlowEngine.buildShape3DTriangles(
    out: MutableList<Tri3D>,
    shapeKind: Int,
    text: String,
    tx: Float, ty: Float, tz: Float,
    rxDeg: Float, ryDeg: Float, rzDeg: Float,
    scale: Float,
    cr: Float, cg: Float, cb: Float, ca: Float,
    roughness: Float, metallic: Float,
    texture: FusionImage?
) {
    val rx = (rxDeg * PI.toFloat()) / 180f
    val ry = (ryDeg * PI.toFloat()) / 180f
    val rz = (rzDeg * PI.toFloat()) / 180f
    val cx = cos(rx); val sx = sin(rx)
    val cy = cos(ry); val sy = sin(ry)
    val cz = cos(rz); val sz = sin(rz)

    fun xform(lx: Float, ly: Float, lz: Float, translate: Boolean): FloatArray {
        val px = lx * (if (translate) scale else 1f)
        val py = ly * (if (translate) scale else 1f)
        val pz = lz * (if (translate) scale else 1f)
        val y1 = py * cx - pz * sx
        val z1 = py * sx + pz * cx
        val x2 = px * cy + z1 * sy
        val z2 = -px * sy + z1 * cy
        val x3 = x2 * cz - y1 * sz
        val y3 = x2 * sz + y1 * cz
        return if (translate) floatArrayOf(x3 + tx, y3 + ty, z2 + tz) else floatArrayOf(x3, y3, z2)
    }

    fun addQuad(
        ax: Float, ay: Float, az: Float, au: Float, av: Float,
        bx: Float, by: Float, bz: Float, bu: Float, bv: Float,
        cxP: Float, cyP: Float, czP: Float, cu: Float, cv: Float,
        dx: Float, dy: Float, dz: Float, du: Float, dv: Float
    ) {
        val p0 = xform(ax, ay, az, true)
        val p1 = xform(bx, by, bz, true)
        val p2 = xform(cxP, cyP, czP, true)
        val p3 = xform(dx, dy, dz, true)
        val e1x = p1[0] - p0[0]; val e1y = p1[1] - p0[1]; val e1z = p1[2] - p0[2]
        val e2x = p2[0] - p0[0]; val e2y = p2[1] - p0[1]; val e2z = p2[2] - p0[2]
        val crossX = e1y * e2z - e1z * e2y
        val crossY = e1z * e2x - e1x * e2z
        val crossZ = e1x * e2y - e1y * e2x
        val nLen = sqrt(crossX * crossX + crossY * crossY + crossZ * crossZ).coerceAtLeast(1e-5f)
        val nx = crossX / nLen; val ny = crossY / nLen; val nz = crossZ / nLen
        out.add(Tri3D(p0[0], p0[1], p0[2], au, av, p1[0], p1[1], p1[2], bu, bv, p2[0], p2[1], p2[2], cu, cv, nx, ny, nz, cr, cg, cb, ca, roughness, metallic, texture))
        out.add(Tri3D(p0[0], p0[1], p0[2], au, av, p2[0], p2[1], p2[2], cu, cv, p3[0], p3[1], p3[2], du, dv, nx, ny, nz, cr, cg, cb, ca, roughness, metallic, texture))
    }

    fun addBox(cxB: Float, cyB: Float, czB: Float, hx: Float, hy: Float, hz: Float) {
        addQuad(cxB - hx, cyB - hy, czB + hz, 0f, 0f, cxB + hx, cyB - hy, czB + hz, 1f, 0f, cxB + hx, cyB + hy, czB + hz, 1f, 1f, cxB - hx, cyB + hy, czB + hz, 0f, 1f)
        addQuad(cxB + hx, cyB - hy, czB - hz, 0f, 0f, cxB - hx, cyB - hy, czB - hz, 1f, 0f, cxB - hx, cyB + hy, czB - hz, 1f, 1f, cxB + hx, cyB + hy, czB - hz, 0f, 1f)
        addQuad(cxB - hx, cyB + hy, czB + hz, 0f, 0f, cxB + hx, cyB + hy, czB + hz, 1f, 0f, cxB + hx, cyB + hy, czB - hz, 1f, 1f, cxB - hx, cyB + hy, czB - hz, 0f, 1f)
        addQuad(cxB - hx, cyB - hy, czB - hz, 0f, 0f, cxB + hx, cyB - hy, czB - hz, 1f, 0f, cxB + hx, cyB - hy, czB + hz, 1f, 1f, cxB - hx, cyB - hy, czB + hz, 0f, 1f)
        addQuad(cxB + hx, cyB - hy, czB + hz, 0f, 0f, cxB + hx, cyB - hy, czB - hz, 1f, 0f, cxB + hx, cyB + hy, czB - hz, 1f, 1f, cxB + hx, cyB + hy, czB + hz, 0f, 1f)
        addQuad(cxB - hx, cyB - hy, czB - hz, 0f, 0f, cxB - hx, cyB - hy, czB + hz, 1f, 0f, cxB - hx, cyB + hy, czB + hz, 1f, 1f, cxB - hx, cyB + hy, czB - hz, 0f, 1f)
    }

    when (shapeKind) {
        1 -> addBox(0f, 0f, 0f, 0.72f, 0.72f, 0.72f) // Cube
        2 -> { // Cylinder
            val segs = 18
            val rad = 0.65f
            val hHalf = 0.78f
            for (i in 0 until segs) {
                val a0 = (i * 2f * PI.toFloat()) / segs
                val a1 = ((i + 1) * 2f * PI.toFloat()) / segs
                val x0 = cos(a0) * rad; val z0 = sin(a0) * rad
                val x1 = cos(a1) * rad; val z1 = sin(a1) * rad
                addQuad(x0, -hHalf, z0, i / segs.toFloat(), 0f, x1, -hHalf, z1, (i + 1f) / segs, 0f, x1, hHalf, z1, (i + 1f) / segs, 1f, x0, hHalf, z0, i / segs.toFloat(), 1f)
            }
        }
        3 -> { // Torus
            val majSeg = 18; val minSeg = 10
            val rMaj = 0.68f; val rMin = 0.24f
            for (i in 0 until majSeg) {
                val u0 = (i * 2f * PI.toFloat()) / majSeg
                val u1 = ((i + 1) * 2f * PI.toFloat()) / majSeg
                for (j in 0 until minSeg) {
                    val v0 = (j * 2f * PI.toFloat()) / minSeg
                    val v1 = ((j + 1) * 2f * PI.toFloat()) / minSeg
                    fun pt(u: Float, v: Float) = floatArrayOf((rMaj + rMin * cos(v)) * cos(u), rMin * sin(v), (rMaj + rMin * cos(v)) * sin(u))
                    val p00 = pt(u0, v0); val p10 = pt(u1, v0); val p11 = pt(u1, v1); val p01 = pt(u0, v1)
                    addQuad(p00[0], p00[1], p00[2], i / majSeg.toFloat(), j / minSeg.toFloat(), p10[0], p10[1], p10[2], (i + 1f) / majSeg, j / minSeg.toFloat(), p11[0], p11[1], p11[2], (i + 1f) / majSeg, (j + 1f) / minSeg, p01[0], p01[1], p01[2], i / majSeg.toFloat(), (j + 1f) / minSeg)
                }
            }
        }
        4 -> addQuad(-0.9f, -0.6f, 0f, 0f, 0f, 0.9f, -0.6f, 0f, 1f, 0f, 0.9f, 0.6f, 0f, 1f, 1f, -0.9f, 0.6f, 0f, 0f, 1f) // Plane
        10 -> { // Text3D extruded voxelized 3D glyphs
            val label = text.take(8).ifEmpty { "3D" }
            val cell = 0.065f
            val charStep = cell * 6f
            val startX = -((label.length - 1) * charStep + cell * 4f) * 0.5f
            for ((ci, ch) in label.withIndex()) {
                val bits = glyphBits5x7(ch)
                if (bits == 0L) continue
                for (gy in 0..6) {
                    for (gx in 0..4) {
                        val shift = (6 - gy) * 5 + (4 - gx)
                        if (((bits ushr shift) and 1L) != 0L) {
                            val vx = startX + ci * charStep + gx * cell
                            val vy = (3 - gy) * cell
                            addBox(vx, vy, 0f, cell * 0.48f, cell * 0.48f, 0.08f)
                        }
                    }
                }
            }
        }
        else -> { // UV Sphere (default)
            val latSeg = 12; val lonSeg = 18; val rad = 0.82f
            for (i in 0 until latSeg) {
                val th0 = (i * PI.toFloat()) / latSeg - PI.toFloat() * 0.5f
                val th1 = ((i + 1) * PI.toFloat()) / latSeg - PI.toFloat() * 0.5f
                for (j in 0 until lonSeg) {
                    val ph0 = (j * 2f * PI.toFloat()) / lonSeg
                    val ph1 = ((j + 1) * 2f * PI.toFloat()) / lonSeg
                    fun sp(th: Float, ph: Float) = floatArrayOf(rad * cos(th) * cos(ph), rad * sin(th), rad * cos(th) * sin(ph))
                    val p00 = sp(th0, ph0); val p10 = sp(th0, ph1); val p11 = sp(th1, ph1); val p01 = sp(th1, ph0)
                    addQuad(p00[0], p00[1], p00[2], j / lonSeg.toFloat(), i / latSeg.toFloat(), p10[0], p10[1], p10[2], (j + 1f) / lonSeg, i / latSeg.toFloat(), p11[0], p11[1], p11[2], (j + 1f) / lonSeg, (i + 1f) / latSeg, p01[0], p01[1], p01[2], j / lonSeg.toFloat(), (i + 1f) / latSeg)
                }
            }
        }
    }
}

internal fun FusionFlowEngine.buildImagePlane3DTriangles(
    out: MutableList<Tri3D>,
    aspect: Float,
    tx: Float, ty: Float, tz: Float,
    rxDeg: Float, ryDeg: Float, rzDeg: Float,
    scale: Float,
    ca: Float,
    texture: FusionImage
) {
    val hw = 0.85f * aspect.coerceIn(0.3f, 3f)
    val hh = 0.85f
    val rx = (rxDeg * PI.toFloat()) / 180f
    val ry = (ryDeg * PI.toFloat()) / 180f
    val rz = (rzDeg * PI.toFloat()) / 180f
    val cx = cos(rx); val sx = sin(rx)
    val cy = cos(ry); val sy = sin(ry)
    val cz = cos(rz); val sz = sin(rz)
    fun xf(lx: Float, ly: Float, lz: Float): FloatArray {
        val px = lx * scale; val py = ly * scale; val pz = lz * scale
        val y1 = py * cx - pz * sx; val z1 = py * sx + pz * cx
        val x2 = px * cy + z1 * sy; val z2 = -px * sy + z1 * cy
        return floatArrayOf(x2 * cz - y1 * sz + tx, x2 * sz + y1 * cz + ty, z2 + tz)
    }
    val p0 = xf(-hw, -hh, 0f); val p1 = xf(hw, -hh, 0f); val p2 = xf(hw, hh, 0f); val p3 = xf(-hw, hh, 0f)
    out.add(Tri3D(p0[0], p0[1], p0[2], 0f, 0f, p1[0], p1[1], p1[2], 1f, 0f, p2[0], p2[1], p2[2], 1f, 1f, 0f, 0f, 1f, 1f, 1f, 1f, ca, 0.7f, 0f, texture))
    out.add(Tri3D(p0[0], p0[1], p0[2], 0f, 0f, p2[0], p2[1], p2[2], 1f, 1f, p3[0], p3[1], p3[2], 0f, 1f, 0f, 0f, 1f, 1f, 1f, 1f, ca, 0.7f, 0f, texture))
}

// =========================================================================
// PARTICLE SIMULATION ENGINE (`pEmitter`, `pDirectionalForce`, `pTurbulence`, `pBounce`, `pKill`, `pRender`)
// 決定論的ラグランジュ・パーティクル物理シミュレーション＆ソフトスプライト描画エンジン
// =========================================================================

internal fun FusionFlowEngine.evalParticleWorkspaceNode(
    rootNode: FusionNode,
    composition: FusionComposition,
    nodesById: Map<String, FusionNode>,
    defaultWidth: Int,
    defaultHeight: Int,
    frameIndex: Long,
    totalDurationFrames: Long,
    transitionProgress: Float?,
    bg2D: FusionImage?,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val chain = ArrayList<FusionNode>(8)
    val visited = HashSet<String>()
    fun collectParticles(nid: String) {
        if (!visited.add(nid)) return
        val raw = nodesById[nid] ?: return
        if (!raw.enabled) return
        composition.pipes.forEach { p ->
            if (p.toNodeId == nid && p.toPortRole in setOf(FusionPortRole.MAGENTA_PARTICLE_3D, FusionPortRole.YELLOW_PRIMARY_BG)) {
                val up = nodesById[p.fromNodeId]
                if (up != null && up.type in setOf(FusionNodeType.P_EMITTER, FusionNodeType.P_DIRECTIONAL_FORCE, FusionNodeType.P_TURBULENCE, FusionNodeType.P_RENDER)) {
                    collectParticles(p.fromNodeId)
                }
            }
        }
        chain.add(resolveAnimatedNode(raw, frameIndex, totalDurationFrames, transitionProgress))
    }
    collectParticles(rootNode.id)

    val emitter = chain.firstOrNull { it.type == FusionNodeType.P_EMITTER } ?: rootNode
    val forces = chain.filter { it.type == FusionNodeType.P_DIRECTIONAL_FORCE || it.type == FusionNodeType.P_TURBULENCE }

    val w = bg2D?.width ?: defaultWidth
    val h = bg2D?.height ?: defaultHeight
    val count = w * h
    val outR = bg2D?.r?.copyOf() ?: FloatArray(count)
    val outG = bg2D?.g?.copyOf() ?: FloatArray(count)
    val outB = bg2D?.b?.copyOf() ?: FloatArray(count)
    val outA = bg2D?.a?.copyOf() ?: FloatArray(count)

    val simEnd = frameIndex.coerceIn(0L, 180L).toInt()
    val rate = (emitter.extraParams["pRate"] ?: 14f).roundToInt().coerceIn(2, 36)
    val lifespan = (emitter.extraParams["pLife"] ?: 54f).roundToInt().coerceIn(8, 180)
    val baseVel = emitter.extraParams["pVel"] ?: 0.011f
    val spriteRadPx = max(2f, min(w, h) * 0.016f * emitter.size.coerceIn(0.2f, 4f))
    val emColorR = emitter.colorR
    val emColorG = emitter.colorG
    val emColorB = emitter.colorB
    val emAlpha = emitter.colorA.coerceIn(0f, 1f)

    val simStart = max(0, simEnd - lifespan)
    for (spawnF in simStart..simEnd) {
        val age = simEnd - spawnF
        if (age < 0 || age >= lifespan) continue
        for (pIdx in 0 until rate) {
            val h1 = valueNoise3D(spawnF * 1.7f, pIdx * 3.1f, 0.5f)
            val h2 = valueNoise3D(spawnF * 2.3f, pIdx * 5.7f, 4.2f)
            val h3 = valueNoise3D(spawnF * 0.9f, pIdx * 7.3f, 9.8f)

            val angleRad = ((emitter.angle + (h1 - 0.5f) * 160f + 90f) * PI.toFloat()) / 180f
            val speed = baseVel * (0.45f + 0.9f * h2)
            var px = emitter.centerX + (h3 - 0.5f) * 0.05f
            var py = emitter.centerY + (h1 - 0.5f) * 0.05f
            var vx = cos(angleRad) * speed
            var vy = sin(angleRad) * speed
            var alive = true

            // Integrate forces step-by-step from spawnF to simEnd
            for (stepT in 0 until age) {
                for (fn in forces) {
                    when (fn.type) {
                        FusionNodeType.P_DIRECTIONAL_FORCE -> {
                            val dirAngle = ((if (abs(fn.angle) < EPS) -90f else fn.angle) * PI.toFloat()) / 180f
                            val mag = fn.extraParams["pForce"] ?: (fn.glowStrength * 0.0007f)
                            vx += cos(dirAngle) * mag
                            vy += sin(dirAngle) * mag
                        }
                        FusionNodeType.P_TURBULENCE -> {
                            val sub = (fn.extraParams["subTool"] ?: 0f).roundToInt()
                            if (sub == 20) {
                                // pBounce floor plane at fn.centerY (default 0.18)
                                val floorY = if (abs(fn.centerY - 0.5f) < EPS) 0.18f else fn.centerY
                                val rest = (fn.extraParams["pRestitution"] ?: 0.72f).coerceIn(0f, 1f)
                                if (py + vy < floorY && vy < 0f) {
                                    py = floorY
                                    vy = -vy * rest
                                    vx *= 0.92f
                                }
                            } else if (sub == 21) {
                                // pKill boundary radius around fn.centerX/Y
                                val killR = fn.extraParams["pKillRadius"] ?: 0.42f
                                if (hypot(px - fn.centerX, py - fn.centerY) > killR) {
                                    alive = false
                                }
                            } else {
                                val strength = fn.extraParams["pTurb"] ?: (fn.noiseContrast * 0.0018f)
                                val freq = fn.noiseDetail.coerceAtLeast(1f) * 3f
                                val txN = valueNoise3D(px * freq, py * freq, (spawnF + stepT) * 0.08f) - 0.5f
                                val tyN = valueNoise3D(px * freq + 17f, py * freq + 29f, (spawnF + stepT) * 0.08f) - 0.5f
                                vx += txN * strength
                                vy += tyN * strength
                            }
                        }
                        else -> {}
                    }
                }
                if (!alive) break
                px += vx
                py += vy
            }
            if (!alive) continue

            val lifeFrac = 1f - (age.toFloat() / lifespan.toFloat())
            val pAlpha = (lifeFrac * emAlpha * 0.85f).coerceIn(0f, 1f)
            if (pAlpha <= 0.01f) continue

            val cxPx = px * w
            val cyPx = (1f - py) * h
            val rInt = ceil(spriteRadPx).toInt()
            val xMin = floor(cxPx - rInt).toInt().coerceIn(0, w - 1)
            val xMax = ceil(cxPx + rInt).toInt().coerceIn(0, w - 1)
            val yMin = floor(cyPx - rInt).toInt().coerceIn(0, h - 1)
            val yMax = ceil(cyPx + rInt).toInt().coerceIn(0, h - 1)

            for (sy in yMin..yMax) {
                val dy = (sy + 0.5f) - cyPx
                val row = sy * w
                for (sx in xMin..xMax) {
                    val dx = (sx + 0.5f) - cxPx
                    val d = hypot(dx, dy) / spriteRadPx
                    if (d < 1f) {
                        val falloff = (1f - d * d).pow(2f) * pAlpha
                        val idx = row + sx
                        outR[idx] += emColorR * falloff
                        outG[idx] += emColorG * falloff
                        outB[idx] += emColorB * falloff
                        outA[idx] = (outA[idx] + falloff * (1f - outA[idx])).coerceIn(0f, 1f)
                    }
                }
            }
        }
    }

    return applyGeneratorMaskAndBlend(rootNode, FusionImage(w, h, outR, outG, outB, outA), effectMask, garbageMask)
}

// =========================================================================
// RASTERIZATION, MASKING, SPLINE, COLOR & FONT HELPERS
// 2Dアフィン逆変換リサンプリング・マスク合成・Bスプライン細分割・3Dノイズ・5x7フォント共通ヘルパー
// =========================================================================

internal fun FusionFlowEngine.rasterizeTransform(
    src: FusionImage,
    matrix: Affine2D,
    outWidth: Int,
    outHeight: Int,
    edgesMode: String = "Canvas"
): FusionImage {
    if (outWidth <= 0 || outHeight <= 0 || src.width <= 0 || src.height <= 0) {
        return FusionImage.transparent(outWidth.coerceAtLeast(1), outHeight.coerceAtLeast(1))
    }
    if (matrix.isIdentity() && src.width == outWidth && src.height == outHeight) {
        return FusionImage(outWidth, outHeight, src.r.copyOf(), src.g.copyOf(), src.b.copyOf(), src.a.copyOf())
    }
    val count = outWidth * outHeight
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)

    val inv = matrix.invertOrNull() ?: return FusionImage(outWidth, outHeight, outR, outG, outB, outA)
    val sw = src.width
    val sh = src.height
    val isCanvasEdge = edgesMode.equals("Canvas", ignoreCase = true)

    for (py in 0 until outHeight) {
        val vDst = 1f - (py + 0.5f) / outHeight
        val row = py * outWidth
        for (px in 0 until outWidth) {
            val uDst = (px + 0.5f) / outWidth
            val uSrc = inv.m00 * uDst + inv.m01 * vDst + inv.m02
            val vSrc = inv.m10 * uDst + inv.m11 * vDst + inv.m12

            val sx = uSrc * sw - 0.5f
            val sy = (1f - vSrc) * sh - 0.5f
            if (isCanvasEdge && (sx < -0.5f || sx > sw - 0.5f || sy < -0.5f || sy > sh - 0.5f)) continue

            val idx = row + px
            outR[idx] = sampleEdgeBilinear(src.r, sw, sh, sx, sy, edgesMode)
            outG[idx] = sampleEdgeBilinear(src.g, sw, sh, sx, sy, edgesMode)
            outB[idx] = sampleEdgeBilinear(src.b, sw, sh, sx, sy, edgesMode)
            outA[idx] = sampleEdgeBilinear(src.a, sw, sh, sx, sy, edgesMode).coerceIn(0f, 1f)
        }
    }
    return FusionImage(outWidth, outHeight, outR, outG, outB, outA)
}

internal fun FusionFlowEngine.sampleEdgeBilinear(plane: FloatArray, w: Int, h: Int, sx: Float, sy: Float, edgesMode: String): Float {
    val x0 = floor(sx).toInt()
    val y0 = floor(sy).toInt()
    val x1 = x0 + 1
    val y1 = y0 + 1
    val fx = sx - x0
    val fy = sy - y0
    val mode = edgesMode.lowercase()

    fun mapCoord(c: Int, limit: Int): Int = when (mode) {
        "wrap" -> ((c % limit) + limit) % limit
        "duplicate" -> c.coerceIn(0, limit - 1)
        "mirror" -> {
            val period = max(1, limit * 2)
            val m = ((c % period) + period) % period
            if (m < limit) m else (period - 1 - m).coerceIn(0, limit - 1)
        }
        else -> c
    }

    fun fetch(xi: Int, yi: Int): Float {
        if (mode == "canvas" || mode.isEmpty()) {
            return if (xi in 0 until w && yi in 0 until h) plane[yi * w + xi] else 0f
        }
        val mx = mapCoord(xi, w)
        val my = mapCoord(yi, h)
        return plane[my * w + mx]
    }

    val top = fetch(x0, y0) * (1f - fx) + fetch(x1, y0) * fx
    val bot = fetch(x0, y1) * (1f - fx) + fetch(x1, y1) * fx
    return top * (1f - fy) + bot * fy
}

internal fun FusionFlowEngine.invertAlphaMask(mask: FusionImage): FusionImage {
    val count = mask.width * mask.height
    val inv = FloatArray(count) { (1f - mask.a[it]).coerceIn(0f, 1f) }
    return FusionImage(mask.width, mask.height, inv.copyOf(), inv.copyOf(), inv.copyOf(), inv)
}

internal fun FusionFlowEngine.applyCommonMaskAndBlend(
    node: FusionNode,
    dry: FusionImage,
    wet: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val blend = node.blend.coerceIn(0f, 1f)
    if (effectMask == null && garbageMask == null && blend >= 1f - EPS) {
        return wet
    }

    val w = wet.width
    val h = wet.height
    val count = w * h
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)

    for (i in 0 until count) {
        val px = i % w
        val py = i / w
        var m = blend
        if (effectMask != null) {
            m *= sampleMaskAlpha(effectMask, px, py, w, h)
        }
        if (garbageMask != null) {
            m *= (1f - sampleMaskAlpha(garbageMask, px, py, w, h))
        }
        m = m.coerceIn(0f, 1f)
        outR[i] = dry.r[i] + (wet.r[i] - dry.r[i]) * m
        outG[i] = dry.g[i] + (wet.g[i] - dry.g[i]) * m
        outB[i] = dry.b[i] + (wet.b[i] - dry.b[i]) * m
        outA[i] = (dry.a[i] + (wet.a[i] - dry.a[i]) * m).coerceIn(0f, 1f)
    }
    return FusionImage(w, h, outR, outG, outB, outA)
}

internal fun FusionFlowEngine.applyGeneratorMaskAndBlend(
    node: FusionNode,
    gen: FusionImage,
    effectMask: FusionImage?,
    garbageMask: FusionImage?
): FusionImage {
    val blend = node.blend.coerceIn(0f, 1f)
    if (effectMask == null && garbageMask == null && blend >= 1f - EPS) {
        return gen
    }

    val w = gen.width
    val h = gen.height
    val count = w * h
    val outR = FloatArray(count)
    val outG = FloatArray(count)
    val outB = FloatArray(count)
    val outA = FloatArray(count)

    for (i in 0 until count) {
        val px = i % w
        val py = i / w
        var m = blend
        if (effectMask != null) {
            m *= sampleMaskAlpha(effectMask, px, py, w, h)
        }
        if (garbageMask != null) {
            m *= (1f - sampleMaskAlpha(garbageMask, px, py, w, h))
        }
        m = m.coerceIn(0f, 1f)
        val rgbScale = if (node.multiplyByMask) m else blend
        outR[i] = gen.r[i] * rgbScale
        outG[i] = gen.g[i] * rgbScale
        outB[i] = gen.b[i] * rgbScale
        outA[i] = (gen.a[i] * m).coerceIn(0f, 1f)
    }
    return FusionImage(w, h, outR, outG, outB, outA)
}

internal fun FusionFlowEngine.sampleMaskAlpha(mask: FusionImage, x: Int, y: Int, targetW: Int, targetH: Int): Float {
    if (mask.width <= 0 || mask.height <= 0 || targetW <= 0 || targetH <= 0 || mask.a.isEmpty()) {
        return 0f
    }
    if (mask.width == targetW && mask.height == targetH) {
        val directIdx = y * targetW + x
        return if (directIdx in mask.a.indices) {
            (mask.a[directIdx].takeIf { it.isFinite() } ?: 0f).coerceIn(0f, 1f)
        } else 0f
    }
    val mx = ((x + 0.5f) * mask.width / targetW).toInt().coerceIn(0, (mask.width - 1).coerceAtLeast(0))
    val my = ((y + 0.5f) * mask.height / targetH).toInt().coerceIn(0, (mask.height - 1).coerceAtLeast(0))
    val idx = my * mask.width + mx
    return if (idx in mask.a.indices) {
        (mask.a[idx].takeIf { it.isFinite() } ?: 0f).coerceIn(0f, 1f)
    } else 0f
}

internal fun FusionFlowEngine.evalBlendMode1D(bg: Float, fg: Float, mode: String): Float = when (mode) {
    "dissolve" -> fg
    "screen" -> 1f - (1f - fg) * (1f - bg)
    "multiply" -> fg * bg
    "overlay" -> if (bg < 0.5f) 2f * fg * bg else 1f - 2f * (1f - fg) * (1f - bg)
    "hard light", "hardlight" -> if (fg < 0.5f) 2f * fg * bg else 1f - 2f * (1f - fg) * (1f - bg)
    "soft light", "softlight" -> (1f - 2f * fg) * bg * bg + 2f * fg * bg
    "vivid light", "vividlight" -> if (fg < 0.5f) {
        if (fg <= EPS) 0f else (1f - min(1f, (1f - bg) / (2f * fg))).coerceIn(0f, 1f)
    } else {
        if (fg >= 1f - EPS) 1f else min(1f, bg / (2f * (1f - fg))).coerceIn(0f, 1f)
    }
    "linear light", "linearlight" -> (bg + 2f * fg - 1f).coerceIn(0f, 1f)
    "pin light", "pinlight" -> if (fg < 0.5f) min(bg, 2f * fg) else max(bg, 2f * fg - 1f)
    "darken", "darker color" -> min(fg, bg)
    "lighten", "lighter color" -> max(fg, bg)
    "color dodge" -> if (fg >= 1f - EPS) 1f else min(1f, bg / (1f - fg))
    "color burn" -> if (fg <= EPS) 0f else 1f - min(1f, (1f - bg) / fg)
    "linear burn" -> max(0f, bg + fg - 1f)
    "difference" -> abs(fg - bg)
    "exclusion" -> fg + bg - 2f * fg * bg
    "subtract" -> max(0f, bg - fg)
    "hypotenuse" -> hypot(bg, fg)
    "geometric" -> 2f * bg * fg / (bg + fg).coerceAtLeast(EPS)
    "add", "linear dodge", "linear dodge (add)" -> fg + bg
    else -> fg
}

internal fun FusionFlowEngine.separableBlur2Pass(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
    val pass1 = separableBoxPass(src, w, h, radius)
    return separableBoxPass(pass1, w, h, max(1, radius / 2))
}

internal fun FusionFlowEngine.separableBoxPass(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
    val r = radius.coerceIn(1, max(w, h))
    val tmp = FloatArray(w * h)
    val dst = FloatArray(w * h)
    val inv = 1f / (2 * r + 1).toFloat()

    for (y in 0 until h) {
        val row = y * w
        var acc = 0f
        for (k in -r..r) acc += src[row + k.coerceIn(0, w - 1)]
        for (x in 0 until w) {
            tmp[row + x] = acc * inv
            acc += src[row + (x + r + 1).coerceAtMost(w - 1)] - src[row + (x - r).coerceAtLeast(0)]
        }
    }
    for (x in 0 until w) {
        var acc = 0f
        for (k in -r..r) acc += tmp[k.coerceIn(0, h - 1) * w + x]
        for (y in 0 until h) {
            dst[y * w + x] = acc * inv
            acc += tmp[(y + r + 1).coerceAtMost(h - 1) * w + x] - tmp[(y - r).coerceAtLeast(0) * w + x]
        }
    }
    return dst
}

internal fun FusionFlowEngine.defaultPolygonVerticesImpl(): List<CurveControlPoint> = listOf(
    CurveControlPoint(0.50f, 0.76f),
    CurveControlPoint(0.73f, 0.62f),
    CurveControlPoint(0.68f, 0.28f),
    CurveControlPoint(0.50f, 0.22f),
    CurveControlPoint(0.32f, 0.28f),
    CurveControlPoint(0.27f, 0.62f)
)

internal fun FusionFlowEngine.subdivideClosedCubicBSpline(
    ctrl: List<CurveControlPoint>,
    stepsPerSegment: Int
): List<CurveControlPoint> {
    val n = ctrl.size
    if (n < 3) return ctrl
    val out = ArrayList<CurveControlPoint>(n * stepsPerSegment)
    for (i in 0 until n) {
        val p0 = ctrl[(i - 1 + n) % n]
        val p1 = ctrl[i]
        val p2 = ctrl[(i + 1) % n]
        val p3 = ctrl[(i + 2) % n]
        for (s in 0 until stepsPerSegment) {
            val t = s.toFloat() / stepsPerSegment
            val t2 = t * t
            val t3 = t2 * t
            val b0 = (-t3 + 3f * t2 - 3f * t + 1f) / 6f
            val b1 = (3f * t3 - 6f * t2 + 4f) / 6f
            val b2 = (-3f * t3 + 3f * t2 + 3f * t + 1f) / 6f
            val b3 = t3 / 6f
            out.add(
                CurveControlPoint(
                    x = b0 * p0.x + b1 * p1.x + b2 * p2.x + b3 * p3.x,
                    y = b0 * p0.y + b1 * p1.y + b2 * p2.y + b3 * p3.y
                )
            )
        }
    }
    return out
}

/** Signed distance from `(px, py)` to closed polygon `(vx, vy)` (negative inside, positive outside). */
internal fun FusionFlowEngine.signedDistPolygon(px: Float, py: Float, vx: FloatArray, vy: FloatArray): Float {
    val n = vx.size
    if (n < 3) return 1f
    var d2 = Float.MAX_VALUE
    var sign = 1f
    var j = n - 1
    for (i in 0 until n) {
        val ex = vx[j] - vx[i]
        val ey = vy[j] - vy[i]
        val wx = px - vx[i]
        val wy = py - vy[i]
        val denom = (ex * ex + ey * ey).coerceAtLeast(1e-6f)
        val t = ((wx * ex + wy * ey) / denom).coerceIn(0f, 1f)
        val bx = wx - ex * t
        val by = wy - ey * t
        d2 = min(d2, bx * bx + by * by)

        val c1 = py >= vy[i]
        val c2 = py < vy[j]
        val c3 = ex * wy > ey * wx
        if ((c1 && c2 && c3) || (!c1 && !c2 && !c3)) {
            sign = -sign
        }
        j = i
    }
    return sign * sqrt(d2)
}

internal fun FusionFlowEngine.evalPiecewiseCurve(pts: List<CurveControlPoint>, x: Float): Float {
    if (pts.isEmpty()) return x
    if (x <= pts.first().x) return pts.first().y
    if (x >= pts.last().x) return pts.last().y
    for (i in 0 until pts.size - 1) {
        val p0 = pts[i]
        val p1 = pts[i + 1]
        if (x in p0.x..p1.x) {
            val dx = (p1.x - p0.x).coerceAtLeast(1e-5f)
            val t = (x - p0.x) / dx
            val st = t * t * (3f - 2f * t)
            return p0.y + (p1.y - p0.y) * st
        }
    }
    return x
}

internal fun FusionFlowEngine.sampleLut1D(lut: FloatArray, v: Float): Float {
    if (v <= 0f) return lut.first()
    if (v >= 1f) return lut.last()
    val f = v * (lut.size - 1)
    val i0 = floor(f).toInt().coerceIn(0, lut.size - 1)
    val i1 = (i0 + 1).coerceAtMost(lut.size - 1)
    val frac = f - i0
    return lut[i0] + (lut[i1] - lut[i0]) * frac
}

internal fun FusionFlowEngine.rgbToHsv(r: Float, g: Float, b: Float): FloatArray {
    val mx = max(r, max(g, b))
    val mn = min(r, min(g, b))
    val d = mx - mn
    val s = if (mx <= EPS) 0f else d / mx
    val h = when {
        d <= EPS -> 0f
        mx == r -> (((g - b) / d) % 6f + 6f) % 6f / 6f
        mx == g -> (((b - r) / d) + 2f) / 6f
        else -> (((r - g) / d) + 4f) / 6f
    }
    return floatArrayOf(h, s, mx)
}

internal fun FusionFlowEngine.hsvToRgb(h: Float, s: Float, v: Float): FloatArray {
    val i = floor(h * 6f).toInt()
    val f = h * 6f - i
    val p = v * (1f - s)
    val q = v * (1f - f * s)
    val t = v * (1f - (1f - f) * s)
    return when (((i % 6) + 6) % 6) {
        0 -> floatArrayOf(v, t, p)
        1 -> floatArrayOf(q, v, p)
        2 -> floatArrayOf(p, v, t)
        3 -> floatArrayOf(p, q, v)
        4 -> floatArrayOf(t, p, v)
        else -> floatArrayOf(v, p, q)
    }
}

internal fun FusionFlowEngine.invert3x3(m: FloatArray): FloatArray? {
    val c00 = m[4] * m[8] - m[5] * m[7]
    val c01 = -(m[3] * m[8] - m[5] * m[6])
    val c02 = m[3] * m[7] - m[4] * m[6]
    val det = m[0] * c00 + m[1] * c01 + m[2] * c02
    if (abs(det) < 1e-8f) return null
    val inv = 1f / det
    return floatArrayOf(
        c00 * inv,
        -(m[1] * m[8] - m[2] * m[7]) * inv,
        (m[1] * m[5] - m[2] * m[4]) * inv,
        c01 * inv,
        (m[0] * m[8] - m[2] * m[6]) * inv,
        -(m[0] * m[5] - m[2] * m[3]) * inv,
        c02 * inv,
        -(m[0] * m[7] - m[1] * m[6]) * inv,
        (m[0] * m[4] - m[1] * m[3]) * inv
    )
}

internal fun FusionFlowEngine.parseHexColorRgb(hex: Long, defR: Float, defG: Float, defB: Float): FloatArray {
    val rgb = hex and 0xFFFFFFL
    return floatArrayOf(
        ((rgb shr 16) and 0xFFL) / 255f,
        ((rgb shr 8) and 0xFFL) / 255f,
        (rgb and 0xFFL) / 255f
    )
}

internal fun FusionFlowEngine.parseHexColorRgb(hex: String, defR: Float, defG: Float, defB: Float): FloatArray {
    val clean = hex.trim().removePrefix("#")
    if (clean.length != 6 && clean.length != 8) return floatArrayOf(defR, defG, defB)
    val v = clean.toLongOrNull(16) ?: return floatArrayOf(defR, defG, defB)
    val rgb = if (clean.length == 8) (v and 0xFFFFFFL) else v
    return floatArrayOf(
        ((rgb shr 16) and 0xFFL) / 255f,
        ((rgb shr 8) and 0xFFL) / 255f,
        (rgb and 0xFFL) / 255f
    )
}

internal fun FusionFlowEngine.valueNoise3D(x: Float, y: Float, z: Float): Float {
    val ix = floor(x).toInt()
    val iy = floor(y).toInt()
    val iz = floor(z).toInt()
    val fx = x - ix
    val fy = y - iy
    val fz = z - iz

    val ux = fx * fx * (3f - 2f * fx)
    val uy = fy * fy * (3f - 2f * fy)
    val uz = fz * fz * (3f - 2f * fz)

    fun hash(hx: Int, hy: Int, hz: Int): Float {
        var n = hx * 374761393 + hy * 668265263 + hz * 2147483647.toInt()
        n = (n xor (n ushr 13)) * 1274126177
        n = n xor (n ushr 16)
        return ((n and 0x7FFFFFFF).toFloat()) / 2147483647f
    }

    val c000 = hash(ix, iy, iz)
    val c100 = hash(ix + 1, iy, iz)
    val c010 = hash(ix, iy + 1, iz)
    val c110 = hash(ix + 1, iy + 1, iz)
    val c001 = hash(ix, iy, iz + 1)
    val c101 = hash(ix + 1, iy, iz + 1)
    val c011 = hash(ix, iy + 1, iz + 1)
    val c111 = hash(ix + 1, iy + 1, iz + 1)

    val x00 = c000 + ux * (c100 - c000)
    val x10 = c010 + ux * (c110 - c010)
    val x01 = c001 + ux * (c101 - c001)
    val x11 = c011 + ux * (c111 - c011)

    val y0 = x00 + uy * (x10 - x00)
    val y1 = x01 + uy * (x11 - x01)
    return y0 + uz * (y1 - y0)
}

internal fun FusionFlowEngine.smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val span = edge1 - edge0
    if (abs(span) < 1e-6f) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / span).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun FusionFlowEngine.argbToPremultipliedImage(pixels: IntArray, width: Int, height: Int): FusionImage {
    val total = width * height
    val count = min(pixels.size, total)
    val r = FloatArray(total)
    val g = FloatArray(total)
    val b = FloatArray(total)
    val a = FloatArray(total)
    val inv255 = 1f / 255f
    for (i in 0 until count) {
        val argb = pixels[i]
        val af = ((argb ushr 24) and 0xFF) * inv255
        r[i] = ((argb ushr 16) and 0xFF) * inv255 * af
        g[i] = ((argb ushr 8) and 0xFF) * inv255 * af
        b[i] = (argb and 0xFF) * inv255 * af
        a[i] = af
    }
    return FusionImage(width, height, r, g, b, a)
}

internal fun FusionFlowEngine.safeRoundToInt(v: Float, fallback: Int = 0): Int =
    if (v.isFinite()) v.roundToInt() else fallback

internal fun FusionFlowEngine.premultipliedImageToArgb(img: FusionImage, requestedSize: Int): IntArray {
    val total = img.width * img.height
    val out = IntArray(max(total, requestedSize).coerceAtLeast(0))
    val limit = min(total, out.size)
    for (i in 0 until limit) {
        val rawA = img.a[i]
        val af = (if (rawA.isFinite()) rawA else 0f).coerceIn(0f, 1f)
        val aInt = safeRoundToInt(af * 255f, 0).coerceIn(0, 255)
        val rr = if (img.r[i].isFinite()) img.r[i] else 0f
        val gg = if (img.g[i].isFinite()) img.g[i] else 0f
        val bb = if (img.b[i].isFinite()) img.b[i] else 0f
        if (aInt == 0) {
            val rEmissive = safeRoundToInt(rr * 255f, 0).coerceIn(0, 255)
            val gEmissive = safeRoundToInt(gg * 255f, 0).coerceIn(0, 255)
            val bEmissive = safeRoundToInt(bb * 255f, 0).coerceIn(0, 255)
            out[i] = (rEmissive shl 16) or (gEmissive shl 8) or bEmissive
        } else if (aInt == 255) {
            val rInt = safeRoundToInt(rr * 255f, 0).coerceIn(0, 255)
            val gInt = safeRoundToInt(gg * 255f, 0).coerceIn(0, 255)
            val bInt = safeRoundToInt(bb * 255f, 0).coerceIn(0, 255)
            out[i] = (0xFF shl 24) or (rInt shl 16) or (gInt shl 8) or bInt
        } else {
            val invA = 1f / af
            val rInt = safeRoundToInt(rr * invA * 255f, 0).coerceIn(0, 255)
            val gInt = safeRoundToInt(gg * invA * 255f, 0).coerceIn(0, 255)
            val bInt = safeRoundToInt(bb * invA * 255f, 0).coerceIn(0, 255)
            out[i] = (aInt shl 24) or (rInt shl 16) or (gInt shl 8) or bInt
        }
    }
    return out
}

// Compact 5x7 bitmap font (35 bits: row 0 in bits 34..30 down to row 6 in bits 4..0)
internal fun FusionFlowEngine.glyphBits5x7(ch: Char): Long = when (ch.uppercaseChar()) {
    'A' -> 0b01110_10001_10001_11111_10001_10001_10001L
    'B' -> 0b11110_10001_10001_11110_10001_10001_11110L
    'C' -> 0b01110_10001_10000_10000_10000_10001_01110L
    'D' -> 0b11100_10010_10001_10001_10001_10010_11100L
    'E' -> 0b11111_10000_10000_11110_10000_10000_11111L
    'F' -> 0b11111_10000_10000_11110_10000_10000_10000L
    'G' -> 0b01110_10001_10000_10111_10001_10001_01110L
    'H' -> 0b10001_10001_10001_11111_10001_10001_10001L
    'I' -> 0b01110_00100_00100_00100_00100_00100_01110L
    'J' -> 0b00111_00010_00010_00010_10010_10010_01100L
    'K' -> 0b10001_10010_10100_11000_10100_10010_10001L
    'L' -> 0b10000_10000_10000_10000_10000_10000_11111L
    'M' -> 0b10001_11011_10101_10101_10001_10001_10001L
    'N' -> 0b10001_11001_10101_10011_10001_10001_10001L
    'O' -> 0b01110_10001_10001_10001_10001_10001_01110L
    'P' -> 0b11110_10001_10001_11110_10000_10000_10000L
    'Q' -> 0b01110_10001_10001_10001_10101_10010_01101L
    'R' -> 0b11110_10001_10001_11110_10100_10010_10001L
    'S' -> 0b01111_10000_10000_01110_00001_00001_11110L
    'T' -> 0b11111_00100_00100_00100_00100_00100_00100L
    'U' -> 0b10001_10001_10001_10001_10001_10001_01110L
    'V' -> 0b10001_10001_10001_10001_10001_01010_00100L
    'W' -> 0b10001_10001_10001_10101_10101_11011_10001L
    'X' -> 0b10001_10001_01010_00100_01010_10001_10001L
    'Y' -> 0b10001_10001_01010_00100_00100_00100_00100L
    'Z' -> 0b11111_00001_00010_00100_01000_10000_11111L
    '0' -> 0b01110_10001_10011_10101_11001_10001_01110L
    '1' -> 0b00100_01100_00100_00100_00100_00100_01110L
    '2' -> 0b01110_10001_00001_00110_01000_10000_11111L
    '3' -> 0b11110_00001_00001_01110_00001_00001_11110L
    '4' -> 0b00010_00110_01010_10010_11111_00010_00010L
    '5' -> 0b11111_10000_11110_00001_00001_10001_01110L
    '6' -> 0b00110_01000_10000_11110_10001_10001_01110L
    '7' -> 0b11111_00001_00010_00100_01000_01000_01000L
    '8' -> 0b01110_10001_10001_01110_10001_10001_01110L
    '9' -> 0b01110_10001_10001_01111_00001_00010_01100L
    '+' -> 0b00000_00100_00100_11111_00100_00100_00000L
    '-' -> 0b00000_00000_00000_11111_00000_00000_00000L
    '_' -> 0b00000_00000_00000_00000_00000_00000_11111L
    '.' -> 0b00000_00000_00000_00000_00000_01100_01100L
    ',' -> 0b00000_00000_00000_00000_00100_00100_01000L
    ':' -> 0b00000_01100_01100_00000_01100_01100_00000L
    '/' -> 0b00001_00010_00010_00100_01000_01000_10000L
    '(' -> 0b00010_00100_01000_01000_01000_00100_00010L
    ')' -> 0b01000_00100_00010_00010_00010_00100_01000L
    '!' -> 0b00100_00100_00100_00100_00100_00000_00100L
    ' ' -> 0L
    else -> if (ch.code > 0xFF && !ch.isWhitespace()) {
        0b11111_10101_11111_10101_11111_10101_11111L
    } else {
        0b01110_10001_00010_00100_00100_00000_00100L
    }
}

internal fun FusionFlowEngine.sampleGlyph5x7(ch: Char, gx: Float, gy: Float): Float {
    if (ch == ' ') return 0f
    val bits = glyphBits5x7(ch)
    if (bits == 0L) return 0f

    fun bitAt(ix: Int, iy: Int): Float {
        if (ix !in 0..4 || iy !in 0..6) return 0f
        val shift = (6 - iy) * 5 + (4 - ix)
        return if (((bits ushr shift) and 1L) != 0L) 1f else 0f
    }

    val cx = gx - 0.5f
    val cy = gy - 0.5f
    val x0 = floor(cx).toInt()
    val y0 = floor(cy).toInt()
    val fx = (cx - x0).coerceIn(0f, 1f)
    val fy = (cy - y0).coerceIn(0f, 1f)

    val top = bitAt(x0, y0) * (1f - fx) + bitAt(x0 + 1, y0) * fx
    val bot = bitAt(x0, y0 + 1) * (1f - fx) + bitAt(x0 + 1, y0 + 1) * fx
    return (top * (1f - fy) + bot * fy).coerceIn(0f, 1f)
}
