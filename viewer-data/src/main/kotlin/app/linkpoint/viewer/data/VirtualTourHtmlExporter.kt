package app.linkpoint.viewer.data

import java.util.Base64
import java.util.Locale

/**
 * Self-contained single-file HTML5 virtual tour generator.
 *
 * Produces an offline-capable HTML document with zero external network requests:
 * - Downscaled JPEG scene images embedded as base64 data URIs
 * - Sanitized scene/hotspot graph JSON (script-breakout safe)
 * - Minimal zero-dependency WebGL equirectangular sphere viewer with 2D fallback
 * - Strictly omits region, parcel, coordinates, and SLURL pins when a scene's
 *   underlying [SnapshotJournalEntry] has null location fields.
 */
object VirtualTourHtmlExporter {

    /** Export-ready payload for one scene in a [VirtualTour]. */
    data class ExportScenePayload(
        val id: String,
        val title: String,
        val initialYawDeg: Float = 0f,
        val initialPitchDeg: Float = 0f,
        val jpegBytes: ByteArray? = null,
        val regionName: String? = null,
        val parcelName: String? = null,
        val x: Int? = null,
        val y: Int? = null,
        val z: Int? = null,
        val slurl: String? = null,
        val hotspots: List<VirtualTourHotspot> = emptyList(),
    ) {
        /** Location is exported only when a valid region name and SLURL are present. */
        val hasExportableLocation: Boolean
            get() = !regionName.isNullOrBlank() && !sanitizeSlurl(slurl).isNullOrBlank()

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is ExportScenePayload) return false
            return id == other.id &&
                title == other.title &&
                initialYawDeg == other.initialYawDeg &&
                initialPitchDeg == other.initialPitchDeg &&
                jpegBytes.contentEquals(other.jpegBytes) &&
                regionName == other.regionName &&
                parcelName == other.parcelName &&
                x == other.x &&
                y == other.y &&
                z == other.z &&
                slurl == other.slurl &&
                hotspots == other.hotspots
        }

        override fun hashCode(): Int {
            var result = id.hashCode()
            result = 31 * result + title.hashCode()
            result = 31 * result + initialYawDeg.hashCode()
            result = 31 * result + initialPitchDeg.hashCode()
            result = 31 * result + (jpegBytes?.contentHashCode() ?: 0)
            result = 31 * result + (regionName?.hashCode() ?: 0)
            result = 31 * result + (parcelName?.hashCode() ?: 0)
            result = 31 * result + (x ?: 0)
            result = 31 * result + (y ?: 0)
            result = 31 * result + (z ?: 0)
            result = 31 * result + (slurl?.hashCode() ?: 0)
            result = 31 * result + hotspots.hashCode()
            return result
        }
    }

    /**
     * Builds an [ExportScenePayload] from a [ResolvedVirtualTourScene] and optional downscaled
     * [jpegBytes], respecting [SnapshotJournalEntry.hasTeleportLocation] so hidden locations
     * are never leaked into exported tours.
     */
    fun buildScenePayload(
        resolved: ResolvedVirtualTourScene,
        jpegBytes: ByteArray?,
    ): ExportScenePayload {
        val entry = resolved.journalEntry
        val allowLocation = entry != null && entry.hasTeleportLocation
        val safeSlurl = if (allowLocation) sanitizeSlurl(entry.slurl) else null
        val filteredHotspots = resolved.scene.hotspots
            .map { it.sanitized() }
            .filter { hotspot ->
                hotspot.type != VirtualTourHotspotType.SLURL || safeSlurl != null
            }
        return ExportScenePayload(
            id = resolved.scene.id,
            title = resolved.displayTitle,
            initialYawDeg = resolved.scene.initialYawDeg,
            initialPitchDeg = resolved.scene.initialPitchDeg,
            jpegBytes = jpegBytes,
            regionName = if (allowLocation) entry.regionName else null,
            parcelName = if (allowLocation) entry.parcelName else null,
            x = if (allowLocation) entry.x else null,
            y = if (allowLocation) entry.y else null,
            z = if (allowLocation) entry.z else null,
            slurl = safeSlurl,
            hotspots = filteredHotspots,
        )
    }

    /**
     * Validates a Second Life SLURL so only safe `https://maps.secondlife.com/...`,
     * `http://maps.secondlife.com/...`, `secondlife://...`, or `hop://...` links are emitted.
     * Rejects `javascript:`, `data:`, `vbscript:`, or arbitrary untrusted schemes.
     */
    fun sanitizeSlurl(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.any { it.isISOControl() || it == '"' || it == '\'' || it == '<' || it == '>' }) {
            return null
        }
        val lower = trimmed.lowercase(Locale.US)
        val allowed = lower.startsWith("https://maps.secondlife.com/") ||
            lower.startsWith("http://maps.secondlife.com/") ||
            lower.startsWith("secondlife://") ||
            lower.startsWith("hop://")
        return if (allowed) trimmed else null
    }

    /** Escapes HTML text content to prevent XSS in `<title>` and fallback markup. */
    fun escapeHtml(text: String): String = buildString(text.length + 8) {
        for (ch in text) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    /**
     * Escapes a JSON string value for safe embedding inside an inline `<script>` tag.
     * Escapes `<`, `>`, `&`, U+2028, and U+2029 so `</script>` or `<!--` sequences can never
     * break out of the script element.
     */
    fun escapeJsonStringForScript(text: String): String = buildString(text.length + 16) {
        append('"')
        for (ch in text) {
            when (ch) {
                '\\' -> append("\\\\")

                '"' -> append("\\\"")

                '\b' -> append("\\b")

                '\u000C' -> append("\\f")

                '\n' -> append("\\n")

                '\r' -> append("\\r")

                '\t' -> append("\\t")

                '<' -> append("\\u003c")

                '>' -> append("\\u003e")

                '&' -> append("\\u0026")

                '\u2028' -> append("\\u2028")

                '\u2029' -> append("\\u2029")

                else -> if (ch.code < 0x20) {
                    append(String.format(Locale.US, "\\u%04x", ch.code))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    /** Generates a self-contained single-file HTML5 virtual tour document. */
    fun generateHtml(
        tourTitle: String,
        scenes: List<ExportScenePayload>,
    ): String {
        val cleanTitle = tourTitle.trim().ifEmpty { VirtualTour.DEFAULT_TOUR_TITLE }
        val escapedTitle = escapeHtml(cleanTitle)
        val tourJson = buildTourJson(cleanTitle, scenes)
        return HTML_TEMPLATE
            .replace("__TOUR_TITLE__", escapedTitle)
            .replace("__TOUR_JSON__", tourJson)
    }

    private fun buildTourJson(
        tourTitle: String,
        scenes: List<ExportScenePayload>,
    ): String = buildString(4096) {
        append("{\"title\":")
        append(escapeJsonStringForScript(tourTitle))
        append(",\"scenes\":[")
        val encoder = Base64.getEncoder()
        scenes.forEachIndexed { index, scene ->
            if (index > 0) append(',')
            val allowLoc = scene.hasExportableLocation
            val safeSlurl = if (allowLoc) sanitizeSlurl(scene.slurl) else null
            append("{\"id\":")
            append(escapeJsonStringForScript(scene.id))
            append(",\"title\":")
            append(escapeJsonStringForScript(scene.title))
            append(",\"initialYaw\":")
            append(formatNumber(scene.initialYawDeg))
            append(",\"initialPitch\":")
            append(formatNumber(scene.initialPitchDeg))
            append(",\"imageDataUri\":")
            val bytes = scene.jpegBytes
            if (bytes != null && bytes.isNotEmpty()) {
                append("\"data:image/jpeg;base64,")
                append(encoder.encodeToString(bytes))
                append('"')
            } else {
                append("null")
            }
            if (allowLoc) {
                append(",\"location\":")
                val coords = if (scene.x != null && scene.y != null && scene.z != null) {
                    "${scene.regionName} (${scene.x}, ${scene.y}, ${scene.z})"
                } else {
                    scene.regionName.orEmpty()
                }
                append(escapeJsonStringForScript(coords))
                append(",\"slurl\":")
                append(escapeJsonStringForScript(safeSlurl.orEmpty()))
            } else {
                append(",\"location\":null,\"slurl\":null")
            }
            append(",\"hotspots\":[")
            val exportableHotspots = scene.hotspots.filter { h ->
                h.type != VirtualTourHotspotType.SLURL || safeSlurl != null
            }
            exportableHotspots.forEachIndexed { hIdx, h ->
                if (hIdx > 0) append(',')
                val clean = h.sanitized()
                append("{\"id\":")
                append(escapeJsonStringForScript(clean.id))
                append(",\"type\":")
                append(escapeJsonStringForScript(clean.type.name))
                append(",\"yaw\":")
                append(formatNumber(clean.yawDeg))
                append(",\"pitch\":")
                append(formatNumber(clean.pitchDeg))
                append(",\"label\":")
                append(escapeJsonStringForScript(clean.label))
                append(",\"targetSceneId\":")
                if (clean.targetSceneId != null) {
                    append(escapeJsonStringForScript(clean.targetSceneId))
                } else {
                    append("null")
                }
                append(",\"note\":")
                append(escapeJsonStringForScript(clean.note))
                append('}')
            }
            append("]}")
        }
        append("]}")
    }

    private fun formatNumber(value: Float): String {
        val safe = if (value.isFinite()) value else 0f
        return String.format(Locale.US, "%.2f", safe)
    }

    private val HTML_TEMPLATE: String =
        """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<title>__TOUR_TITLE__ — Linkpoint 360° Tour</title>
<style>
*{box-sizing:border-box;margin:0;padding:0;-webkit-tap-highlight-color:transparent}
html,body{width:100%;height:100%;overflow:hidden;background:#0b0e15;color:#e0e2ec;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;user-select:none}
#stage{position:fixed;inset:0;width:100%;height:100%;touch-action:none;cursor:grab}
#stage:active{cursor:grabbing}
#glcanvas{width:100%;height:100%;display:block}
#missing{position:fixed;inset:0;display:none;align-items:center;justify-content:center;flex-direction:column;gap:8px;background:#10131a;color:#c2c6d6;text-align:center;padding:24px}
#topbar{position:fixed;top:0;left:0;right:0;z-index:20;display:flex;align-items:center;justify-content:space-between;gap:12px;padding:12px 16px;background:rgba(25,28,35,0.82);backdrop-filter:blur(10px);border-bottom:1px solid rgba(66,71,84,0.4)}
#titleWrap{min-width:0;flex:1}
#tourTitle{font-size:16px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
#sceneSub{font-size:12px;color:#c2c6d6;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;margin-top:2px}
#slurlBtn{display:none;padding:8px 14px;border-radius:999px;background:#4d8eff;color:#00285d;font-size:12px;font-weight:600;text-decoration:none;white-space:nowrap}
#compass{position:fixed;top:68px;left:50%;transform:translateX(-50%);z-index:15;padding:4px 12px;border-radius:999px;background:rgba(25,28,35,0.75);border:1px solid rgba(66,71,84,0.45);font-size:11px;color:#adc6ff;font-weight:600;pointer-events:none}
#hotspots{position:fixed;inset:0;z-index:12;pointer-events:none}
.hs{position:absolute;transform:translate(-50%,-50%);pointer-events:auto;display:flex;flex-direction:column;align-items:center;gap:6px;background:none;border:0;color:#e0e2ec;cursor:pointer}
.hs-ring{width:44px;height:44px;border-radius:50%;background:rgba(25,28,35,0.82);border:2px solid #adc6ff;display:flex;align-items:center;justify-content:center;font-size:18px;color:#adc6ff;box-shadow:0 4px 14px rgba(0,0,0,0.45)}
.hs-lbl{padding:3px 10px;border-radius:999px;background:rgba(25,28,35,0.85);border:1px solid rgba(66,71,84,0.45);font-size:12px;white-space:nowrap}
#infoToast{position:fixed;left:50%;bottom:112px;transform:translateX(-50%);z-index:25;max-width:min(90vw,420px);padding:10px 14px;border-radius:12px;background:rgba(25,28,35,0.92);border:1px solid rgba(173,198,255,0.4);font-size:13px;display:none}
#filmstrip{position:fixed;left:0;right:0;bottom:0;z-index:20;display:flex;gap:8px;overflow-x:auto;padding:12px 16px;background:rgba(25,28,35,0.86);backdrop-filter:blur(10px);border-top:1px solid rgba(66,71,84,0.4)}
.scene-btn{flex:0 0 auto;min-width:116px;padding:10px 12px;border-radius:10px;border:1px solid rgba(66,71,84,0.6);background:#1d2027;color:#e0e2ec;font-size:12px;font-weight:600;cursor:pointer;text-align:left}
.scene-btn.active{border:2px solid #adc6ff;background:#272a31;color:#adc6ff}
</style>
</head>
<body>
<div id="stage">
  <canvas id="glcanvas"></canvas>
  <div id="missing"><strong>Scene image unavailable</strong><span>This panorama could not be embedded in the tour bundle.</span></div>
</div>
<header id="topbar">
  <div id="titleWrap">
    <div id="tourTitle">__TOUR_TITLE__</div>
    <div id="sceneSub"></div>
  </div>
  <a id="slurlBtn" rel="noopener noreferrer">Teleport (SLURL)</a>
</header>
<div id="compass">N 000°</div>
<div id="hotspots"></div>
<div id="infoToast"></div>
<nav id="filmstrip"></nav>
<script>
(function(){
  const TOUR = __TOUR_JSON__;
  const canvas = document.getElementById('glcanvas');
  const stage = document.getElementById('stage');
  const missingEl = document.getElementById('missing');
  const sceneSub = document.getElementById('sceneSub');
  const slurlBtn = document.getElementById('slurlBtn');
  const compassEl = document.getElementById('compass');
  const hotspotsEl = document.getElementById('hotspots');
  const filmstripEl = document.getElementById('filmstrip');
  const infoToast = document.getElementById('infoToast');

  let activeIdx = 0;
  let yaw = 0, pitch = 0, fov = 75;
  let gl = null, prog = null, tex = null, idxCount = 0;
  let uMvp = null;
  let dragging = false, lastX = 0, lastY = 0, pinchDist = 0;

  function normYaw(d){ d = d % 360; return d < 0 ? d + 360 : d; }
  function clampPitch(d){ return Math.max(-85, Math.min(85, d)); }
  function clampFov(d){ return Math.max(45, Math.min(110, d)); }
  function deg2rad(d){ return d * Math.PI / 180; }

  function initGl(){
    gl = canvas.getContext('webgl', {antialias:true});
    if(!gl) return false;
    const vs = 'attribute vec3 aPos;attribute vec2 aUv;uniform mat4 uMvp;varying vec2 vUv;void main(){vUv=aUv;gl_Position=uMvp*vec4(aPos,1.0);}';
    const fs = 'precision mediump float;uniform sampler2D uTex;varying vec2 vUv;void main(){gl_FragColor=texture2D(uTex,vUv);}';
    function sh(t,s){const o=gl.createShader(t);gl.shaderSource(o,s);gl.compileShader(o);return o;}
    prog = gl.createProgram();
    gl.attachShader(prog, sh(gl.VERTEX_SHADER, vs));
    gl.attachShader(prog, sh(gl.FRAGMENT_SHADER, fs));
    gl.linkProgram(prog);
    gl.useProgram(prog);
    const stacks=32, slices=64, pos=[], uv=[], idx=[];
    for(let i=0;i<=stacks;i++){
      const v=i/stacks, phi=v*Math.PI;
      for(let j=0;j<=slices;j++){
        const u=j/slices, theta=u*Math.PI*2;
        pos.push(-Math.sin(phi)*Math.sin(theta), Math.cos(phi), -Math.sin(phi)*Math.cos(theta));
        uv.push(u, v);
      }
    }
    for(let i=0;i<stacks;i++){
      for(let j=0;j<slices;j++){
        const a=i*(slices+1)+j, b=a+slices+1;
        idx.push(a,b,a+1, b,b+1,a+1);
      }
    }
    idxCount = idx.length;
    const pb=gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER,pb); gl.bufferData(gl.ARRAY_BUFFER,new Float32Array(pos),gl.STATIC_DRAW);
    const aPos=gl.getAttribLocation(prog,'aPos'); gl.enableVertexAttribArray(aPos); gl.vertexAttribPointer(aPos,3,gl.FLOAT,false,0,0);
    const ub=gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER,ub); gl.bufferData(gl.ARRAY_BUFFER,new Float32Array(uv),gl.STATIC_DRAW);
    const aUv=gl.getAttribLocation(prog,'aUv'); gl.enableVertexAttribArray(aUv); gl.vertexAttribPointer(aUv,2,gl.FLOAT,false,0,0);
    const ib=gl.createBuffer(); gl.bindBuffer(gl.ELEMENT_ARRAY_BUFFER,ib); gl.bufferData(gl.ELEMENT_ARRAY_BUFFER,new Uint16Array(idx),gl.STATIC_DRAW);
    uMvp = gl.getUniformLocation(prog,'uMvp');
    tex = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, tex);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
    return true;
  }

  function mat4Mul(a,b){
    const o=new Float32Array(16);
    for(let c=0;c<4;c++) for(let r=0;r<4;r++){
      o[c*4+r]=a[0*4+r]*b[c*4+0]+a[1*4+r]*b[c*4+1]+a[2*4+r]*b[c*4+2]+a[3*4+r]*b[c*4+3];
    }
    return o;
  }
  function perspective(fovDeg, aspect, near, far){
    const f=1/Math.tan(deg2rad(fovDeg)/2), nf=1/(near-far);
    return new Float32Array([f/aspect,0,0,0, 0,f,0,0, 0,0,(far+near)*nf,-1, 0,0,2*far*near*nf,0]);
  }
  function rotX(a){const c=Math.cos(a),s=Math.sin(a);return new Float32Array([1,0,0,0, 0,c,s,0, 0,-s,c,0, 0,0,0,1]);}
  function rotY(a){const c=Math.cos(a),s=Math.sin(a);return new Float32Array([c,0,-s,0, 0,1,0,0, s,0,c,0, 0,0,0,1]);}

  function projectHotspot(hYaw, hPitch, w, h){
    const yr=deg2rad(hYaw), pr=deg2rad(hPitch);
    const vx=Math.cos(pr)*Math.sin(yr), vy=Math.sin(pr), vz=-Math.cos(pr)*Math.cos(yr);
    const cy=deg2rad(yaw), cp=deg2rad(pitch);
    const x1=vx*Math.cos(cy)-vz*Math.sin(cy);
    const z1=vx*Math.sin(cy)+vz*Math.cos(cy);
    const y2=vy*Math.cos(cp)+z1*Math.sin(cp);
    const z2=-vy*Math.sin(cp)+z1*Math.cos(cp);
    if(z2 >= -0.05) return null;
    const aspect=w/Math.max(1,h);
    const tanHalf=Math.tan(deg2rad(fov)/2);
    const nx=(x1/(-z2))/(tanHalf*aspect);
    const ny=(y2/(-z2))/tanHalf;
    if(Math.abs(nx)>1.2 || Math.abs(ny)>1.2) return null;
    return {x:(nx*0.5+0.5)*w, y:(0.5-ny*0.5)*h};
  }

  function render(){
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const w = stage.clientWidth || 1, h = stage.clientHeight || 1;
    if(canvas.width !== Math.floor(w*dpr) || canvas.height !== Math.floor(h*dpr)){
      canvas.width = Math.floor(w*dpr);
      canvas.height = Math.floor(h*dpr);
    }
    if(gl){
      gl.viewport(0,0,canvas.width,canvas.height);
      gl.clearColor(0.04,0.05,0.08,1);
      gl.clear(gl.COLOR_BUFFER_BIT);
      const mvp = mat4Mul(perspective(fov, w/h, 0.1, 10), mat4Mul(rotX(deg2rad(pitch)), rotY(deg2rad(yaw))));
      gl.uniformMatrix4fv(uMvp, false, mvp);
      gl.drawElements(gl.TRIANGLES, idxCount, gl.UNSIGNED_SHORT, 0);
    }
    const cardinals=['N','NE','E','SE','S','SW','W','NW'];
    const c = cardinals[Math.round(normYaw(yaw)/45)%8];
    compassEl.textContent = c + ' ' + String(Math.round(normYaw(yaw))).padStart(3,'0') + '°';

    const scene = TOUR.scenes[activeIdx];
    const buttons = hotspotsEl.children;
    if(scene){
      for(let i=0;i<scene.hotspots.length;i++){
        const hs = scene.hotspots[i], btn = buttons[i];
        if(!btn) continue;
        const p = projectHotspot(hs.yaw, hs.pitch, w, h);
        if(p){
          btn.style.display = 'flex';
          btn.style.left = p.x + 'px';
          btn.style.top = p.y + 'px';
        } else {
          btn.style.display = 'none';
        }
      }
    }
  }

  function showToast(msg){
    infoToast.textContent = msg;
    infoToast.style.display = 'block';
    clearTimeout(showToast._t);
    showToast._t = setTimeout(function(){ infoToast.style.display = 'none'; }, 3500);
  }

  function selectScene(index){
    if(!TOUR.scenes.length) return;
    activeIdx = Math.max(0, Math.min(TOUR.scenes.length - 1, index));
    const scene = TOUR.scenes[activeIdx];
    yaw = normYaw(scene.initialYaw || 0);
    pitch = clampPitch(scene.initialPitch || 0);
    const subParts = ['Scene ' + (activeIdx+1) + ' of ' + TOUR.scenes.length, scene.title];
    if(scene.location) subParts.push(scene.location);
    sceneSub.textContent = subParts.join(' · ');
    if(scene.slurl){
      slurlBtn.href = scene.slurl;
      slurlBtn.style.display = 'inline-block';
    } else {
      slurlBtn.removeAttribute('href');
      slurlBtn.style.display = 'none';
    }
    Array.from(filmstripEl.children).forEach(function(el, i){
      el.classList.toggle('active', i === activeIdx);
    });
    hotspotsEl.innerHTML = '';
    scene.hotspots.forEach(function(hs){
      const b = document.createElement('button');
      b.type = 'button';
      b.className = 'hs';
      const ring = document.createElement('span');
      ring.className = 'hs-ring';
      ring.textContent = hs.type === 'PORTAL' ? '›' : (hs.type === 'SLURL' ? '⌖' : 'i');
      const lbl = document.createElement('span');
      lbl.className = 'hs-lbl';
      lbl.textContent = hs.label || (hs.type === 'PORTAL' ? 'Portal' : hs.type);
      b.appendChild(ring);
      b.appendChild(lbl);
      b.addEventListener('click', function(){
        if(hs.type === 'PORTAL' && hs.targetSceneId){
          const targetIdx = TOUR.scenes.findIndex(function(s){ return s.id === hs.targetSceneId; });
          if(targetIdx >= 0) selectScene(targetIdx);
        } else if(hs.type === 'SLURL' && scene.slurl){
          window.location.href = scene.slurl;
        } else {
          showToast(hs.note || hs.label || 'Info');
        }
      });
      hotspotsEl.appendChild(b);
    });

    if(scene.imageDataUri && gl){
      missingEl.style.display = 'none';
      const img = new Image();
      img.onload = function(){
        gl.bindTexture(gl.TEXTURE_2D, tex);
        gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, img);
        render();
      };
      img.onerror = function(){ missingEl.style.display = 'flex'; };
      img.src = scene.imageDataUri;
    } else {
      missingEl.style.display = 'flex';
    }
    render();
  }

  TOUR.scenes.forEach(function(s, i){
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'scene-btn';
    btn.textContent = (i+1) + '. ' + s.title;
    btn.addEventListener('click', function(){ selectScene(i); });
    filmstripEl.appendChild(btn);
  });

  stage.addEventListener('pointerdown', function(e){ dragging=true; lastX=e.clientX; lastY=e.clientY; });
  window.addEventListener('pointermove', function(e){
    if(!dragging) return;
    const dx = e.clientX - lastX, dy = e.clientY - lastY;
    lastX = e.clientX; lastY = e.clientY;
    yaw = normYaw(yaw - dx * 0.25);
    pitch = clampPitch(pitch + dy * 0.25);
    render();
  });
  window.addEventListener('pointerup', function(){ dragging=false; });
  stage.addEventListener('wheel', function(e){
    e.preventDefault();
    fov = clampFov(fov + e.deltaY * 0.05);
    render();
  }, {passive:false});
  stage.addEventListener('touchmove', function(e){
    if(e.touches.length === 2){
      const d = Math.hypot(e.touches[0].clientX-e.touches[1].clientX, e.touches[0].clientY-e.touches[1].clientY);
      if(pinchDist > 0){ fov = clampFov(fov + (pinchDist - d) * 0.12); render(); }
      pinchDist = d;
    }
  }, {passive:true});
  stage.addEventListener('touchend', function(){ pinchDist = 0; });
  window.addEventListener('resize', render);

  initGl();
  selectScene(0);
})();
</script>
</body>
</html>
"""
}
