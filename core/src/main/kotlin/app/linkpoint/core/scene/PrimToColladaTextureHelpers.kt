package app.linkpoint.core.scene

import app.linkpoint.core.util.XmlSupport
import java.io.BufferedWriter

internal fun writeColladaEffect(out: BufferedWriter, face: PrimToColladaExporter.PreparedFaceMeta) {
    val pbr = face.pbr
    val r: Float
    val g: Float
    val b: Float
    val a: Float
    val er: Float
    val eg: Float
    val eb: Float
    val specStrength: Float
    val shininessVal: Float
    if (pbr != null) {
        r = pbr.baseColor.getOrElse(0) { 1f }.coerceIn(0f, 1f)
        g = pbr.baseColor.getOrElse(1) { 1f }.coerceIn(0f, 1f)
        b = pbr.baseColor.getOrElse(2) { 1f }.coerceIn(0f, 1f)
        val rawAlpha = pbr.baseColor.getOrElse(3) { 1f }.coerceIn(0f, 1f)
        a = if (pbr.alphaMode == AlphaMode.OPAQUE) 1f else rawAlpha
        val strength = if (pbr.emissiveStrength.isFinite()) pbr.emissiveStrength.coerceAtLeast(0f) else 1f
        er = (pbr.emissive.getOrElse(0) { 0f } * strength).coerceIn(0f, 1f)
        eg = (pbr.emissive.getOrElse(1) { 0f } * strength).coerceIn(0f, 1f)
        eb = (pbr.emissive.getOrElse(2) { 0f } * strength).coerceIn(0f, 1f)
        val smoothness = 1f - pbr.roughness.coerceIn(0f, 1f)
        specStrength = (smoothness * 0.5f).coerceIn(0f, 1f)
        shininessVal = (smoothness * 128f).coerceIn(0f, 128f)
    } else {
        val app = face.appearance
        r = app.color.getOrElse(0) { 1f }.coerceIn(0f, 1f)
        g = app.color.getOrElse(1) { 1f }.coerceIn(0f, 1f)
        b = app.color.getOrElse(2) { 1f }.coerceIn(0f, 1f)
        a = app.color.getOrElse(3) { 1f }.coerceIn(0f, 1f)
        val emitFactor = if (app.fullbright) 1f else app.glow.coerceIn(0f, 1f)
        er = (r * emitFactor).coerceIn(0f, 1f)
        eg = (g * emitFactor).coerceIn(0f, 1f)
        eb = (b * emitFactor).coerceIn(0f, 1f)
        specStrength = when (app.shininess.coerceIn(0, 3)) {
            1 -> 0.25f
            2 -> 0.55f
            3 -> 0.85f
            else -> 0.05f
        }
        shininessVal = when (app.shininess.coerceIn(0, 3)) {
            1 -> 32f
            2 -> 64f
            3 -> 128f
            else -> 0f
        }
    }
    val effId = XmlSupport.escapeXml(face.effectId, escapeQuotes = true)
    val imageId = face.imageId?.let { XmlSupport.escapeXml(it, escapeQuotes = true) }
    val surfaceSid = if (imageId != null) "$effId-surface" else null
    val samplerSid = if (imageId != null) "$effId-sampler" else null
    out.write("    <effect id=\"$effId\">\n")
    out.write("      <profile_COMMON>\n")
    if (imageId != null && surfaceSid != null && samplerSid != null) {
        out.write("        <newparam sid=\"$surfaceSid\">\n")
        out.write("          <surface type=\"2D\">\n")
        out.write("            <init_from>$imageId</init_from>\n")
        out.write("          </surface>\n")
        out.write("        </newparam>\n")
        out.write("        <newparam sid=\"$samplerSid\">\n")
        out.write("          <sampler2D>\n")
        out.write("            <source>$surfaceSid</source>\n")
        out.write("          </sampler2D>\n")
        out.write("        </newparam>\n")
    }
    out.write("        <technique sid=\"common\">\n")
    out.write("          <phong>\n")
    out.write("            <emission><color sid=\"emission\">${fmt(er)} ${fmt(eg)} ${fmt(eb)} 1</color></emission>\n")
    if (samplerSid != null) {
        out.write("            <diffuse><texture texture=\"$samplerSid\" texcoord=\"UVMap\"/></diffuse>\n")
    } else {
        out.write("            <diffuse><color sid=\"diffuse\">${fmt(r)} ${fmt(g)} ${fmt(b)} ${fmt(a)}</color></diffuse>\n")
    }
    out.write(
        "            <specular><color sid=\"specular\">" +
            "${fmt(specStrength)} ${fmt(specStrength)} ${fmt(specStrength)} 1" +
            "</color></specular>\n",
    )
    out.write("            <shininess><float sid=\"shininess\">${fmt(shininessVal)}</float></shininess>\n")
    out.write("            <transparent opaque=\"A_ONE\"><color>0 0 0 1</color></transparent>\n")
    out.write("            <transparency><float sid=\"transparency\">${fmt(a)}</float></transparency>\n")
    out.write("          </phong>\n")
    out.write("        </technique>\n")
    if (samplerSid != null) {
        out.write("        <extra>\n")
        out.write("          <technique profile=\"LINKPOINT\">\n")
        out.write("            <diffuse_tint><color sid=\"diffuse_tint\">${fmt(r)} ${fmt(g)} ${fmt(b)} ${fmt(a)}</color></diffuse_tint>\n")
        out.write("          </technique>\n")
        out.write("        </extra>\n")
    }
    out.write("      </profile_COMMON>\n")
    out.write("    </effect>\n")
}
