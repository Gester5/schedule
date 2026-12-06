package ru.kchkpz.schedule

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.util.AttributeSet
import android.view.TextureView
import android.view.View
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Нативный GPU-рендерер живых обоев на OpenGL ES 2.0 (TextureView + EGL14).
 * 5 объёмных шейдеров: Космос (Star Nest), Полярное сияние с отражением в воде,
 * 3D-Матрица с оптическим bloom-атласом катаканы 512x512, Дождь на стекле (Heartfelt)
 * и Жидкий шёлк (Неон). Автоматически уходит в сон (0% CPU/GPU) при паузе или выключении.
 */
class LiveBgView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : TextureView(context, attrs), TextureView.SurfaceTextureListener {

    companion object {
        fun chromeBarColor(mode: String, light: Boolean): Int? = when (mode) {
            "matrix" -> Color.parseColor("#010603")
            "stars" -> Color.parseColor("#03040A")
            "aurora" -> Color.parseColor("#020610")
            "rain" -> Color.parseColor("#050B16")
            "particles" -> Color.parseColor(if (light) "#ECECE9" else "#06070D")
            else -> null
        }

        private const val MATRIX_ATLAS_CHARS = "アイウエオカキクケコサシスセソタチツテトナニヌネノハヒフヘホマミムメモヤユヨラリルレロワン0123456789:=*+-<>¦"

        private const val VERTEX_SHADER = """attribute vec2 aPos;
void main() {
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

        private val FRAGMENT_SHADERS: Map<String, String> = mapOf(
            "stars" to """#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform vec2 uRes;
uniform float uTime;
uniform vec3 uAcc1;
uniform vec3 uAcc2;
uniform float uLight;

float hash21(vec2 p) {
    p = fract(p * vec2(234.34, 435.345));
    p += dot(p, p + 34.23);
    return fract(p.x * p.y);
}

float starField(vec2 uv, float t) {
    vec2 gv = fract(uv) - 0.5;
    vec2 id = floor(uv);
    float n = hash21(id);
    if (n < 0.82) return 0.0;
    vec2 offs = vec2(fract(n * 34.5) - 0.5, fract(n * 71.3) - 0.5) * 0.62;
    float d = length(gv - offs);
    float tw = 0.55 + 0.45 * sin(t * (1.8 + n * 4.2) + n * 41.0);
    float core = 0.0052 / max(d * d + 0.0007, 0.0007);
    float crossGlint = max(0.0, 1.0 - abs(gv.x - offs.x) * 26.0) * max(0.0, 1.0 - abs(gv.y - offs.y) * 4.5)
                     + max(0.0, 1.0 - abs(gv.y - offs.y) * 26.0) * max(0.0, 1.0 - abs(gv.x - offs.x) * 4.5);
    return (core * 0.19 + crossGlint * 0.34 * smoothstep(0.94, 0.995, n)) * tw * smoothstep(0.46, 0.02, d);
}

void main() {
    vec2 uv = (gl_FragCoord.xy - 0.5 * uRes) / min(uRes.x, uRes.y);
    vec3 dir = vec3(uv * 0.82, 1.0);
    float t = uTime * 0.011 + 0.36;

    float a1 = 0.52 + sin(uTime * 0.024) * 0.15;
    float a2 = 0.80 + cos(uTime * 0.019) * 0.11;
    mat2 rot1 = mat2(cos(a1), sin(a1), -sin(a1), cos(a1));
    mat2 rot2 = mat2(cos(a2), sin(a2), -sin(a2), cos(a2));
    dir.xz = rot1 * dir.xz;
    dir.xy = rot2 * dir.xy;

    vec3 from = vec3(1.0, 0.5, 0.5) + vec3(t * 1.95, t * 0.95, -2.0);
    from.xz = rot1 * from.xz;
    from.xy = rot2 * from.xy;

    float s = 0.11;
    float fade = 1.0;
    vec3 v = vec3(0.0);
    for (int r = 0; r < 15; r++) {
        vec3 p = from + s * dir * 0.52;
        p = abs(vec3(0.85) - mod(p, vec3(1.70)));
        float pa = 0.0;
        float a = 0.0;
        for (int i = 0; i < 15; i++) {
            float dp = max(dot(p, p), 0.0005);
            p = abs(p) / dp - 0.53;
            float lp = length(p);
            a += abs(lp - pa);
            pa = lp;
        }
        float dm = max(0.0, 0.34 - a * a * 0.001);
        a *= a * a;
        if (r > 5) fade *= 1.0 - dm;
        v += vec3(0.016, 0.028, 0.068) * fade;
        // Rich sapphire-cobalt-violet cosmic gas with warm gold starlight cores
        v += vec3(s * 0.82, s * s * 1.18, s * s * s * s * 1.85) * a * 0.00185 * fade;
        fade *= 0.745;
        s += 0.115;
    }

    v = mix(vec3(length(v)), v, 0.88);
    vec3 col = v * 0.0155;

    // Subtle deep-space Hubble nebula clouds (cobalt + violet + warm galactic band)
    vec2 q = gl_FragCoord.xy / uRes;
    float neb1 = exp(-length((q - vec2(0.70, 0.72)) * vec2(1.0, 1.25)) * 2.1);
    float neb2 = exp(-length((q - vec2(0.24, 0.34)) * vec2(1.1, 1.30)) * 2.4);
    col += vec3(0.045, 0.095, 0.240) * neb1 + vec3(0.115, 0.045, 0.185) * neb2;

    // Crisp foreground parallax stars with diffraction glints
    float fgStars = starField(uv * 7.2 + vec2(uTime * 0.018, uTime * 0.010), uTime)
                  + starField(uv * 12.5 - vec2(uTime * 0.011, -uTime * 0.008) + 19.3, uTime + 4.0) * 0.58;
    col += vec3(0.88, 0.94, 1.0) * fgStars * 0.62;

    // Filmic rolloff and velvety midnight floor
    col = col / (1.0 + col * 0.28);
    col = pow(max(col, vec3(0.0)), vec3(0.92));
    col = max(col, vec3(0.008, 0.012, 0.032));
    gl_FragColor = vec4(col, 1.0);
}
""",
            "aurora" to """#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform vec2 uRes;
uniform float uTime;
uniform vec3 uAcc1;
uniform vec3 uAcc2;
uniform float uLight;

mat2 mm2(float a) {
    float c = cos(a), s = sin(a);
    return mat2(c, s, -s, c);
}

float hash21(vec2 n) {
    return fract(sin(dot(n, vec2(12.9898, 78.233))) * 43758.5453);
}

float tri(float x) {
    return clamp(abs(fract(x) - 0.5), 0.01, 0.49);
}

vec2 tri2(vec2 p) {
    return vec2(tri(p.x) + tri(p.y), tri(p.y + tri(p.x)));
}

float triNoise2d(vec2 p, float spd) {
    float z = 1.8;
    float z2 = 2.5;
    float rz = 0.0;
    p *= mm2(p.x * 0.06);
    vec2 bp = p;
    for (int i = 0; i < 4; i++) {
        vec2 dg = tri2(bp * 1.85) * 0.75;
        dg *= mm2(uTime * spd);
        p -= dg / z2;
        bp *= 1.3;
        z2 *= 0.45;
        z *= 0.42;
        p *= 1.21 + (rz - 1.0) * 0.02;
        rz += tri(p.x + tri(p.y)) * z;
        p *= -mat2(0.95534, 0.29552, -0.29552, 0.95534);
    }
    return clamp(1.0 / pow(max(rz * 29.0, 0.001), 1.3), 0.0, 0.56);
}

vec4 auroraCurtains(vec3 ro, vec3 rd) {
    vec4 col = vec4(0.0);
    vec4 avgCol = vec4(0.0);
    float dither = hash21(gl_FragCoord.xy);
    for (int i = 0; i < 24; i++) {
        float fi = float(i);
        float of = 0.006 * dither * smoothstep(0.0, 12.0, fi);
        float pt = ((0.80 + pow(max(fi, 0.001), 1.4) * 0.0024) - ro.y) / (rd.y * 2.0 + 0.42);
        pt -= of;
        vec3 bpos = ro + pt * rd;
        vec2 p = bpos.zx;
        float rzt = triNoise2d(p, 0.064);
        vec4 col2 = vec4(0.0, 0.0, 0.0, rzt);
        // Full altitude spectrum: emerald bottom -> cyan mid -> luminous violet-magenta top
        vec3 band = mix(
            vec3(0.08, 0.98, 0.55),
            mix(vec3(0.08, 0.78, 0.98), vec3(0.68, 0.26, 0.98), smoothstep(8.0, 22.0, fi)),
            smoothstep(2.0, 14.0, fi)
        );
        col2.rgb = band * rzt * (1.05 + 0.25 * sin(fi * 0.25 + uTime * 0.4));
        avgCol = mix(avgCol, col2, 0.5);
        col += avgCol * exp2(-fi * 0.062 - 2.38) * smoothstep(0.0, 4.0, fi);
    }
    col *= clamp(rd.y * 12.5 + 0.42, 0.0, 1.0);
    return col * 1.95;
}

float polarStars(vec2 uv) {
    float s = 0.0;
    for (int k = 0; k < 2; k++) {
        float fk = float(k);
        vec2 st = uv * (38.0 + fk * 34.0) + fk * 17.3;
        vec2 id = floor(st);
        vec2 gv = fract(st) - 0.5;
        float n = hash21(id + fk * 91.7);
        if (n > 0.935) {
            vec2 off = vec2(fract(n * 73.1) - 0.5, fract(n * 19.7) - 0.5) * 0.56;
            float d = length(gv - off);
            float tw = 0.52 + 0.48 * sin(uTime * (1.6 + n * 4.5) + n * 39.0);
            s += smoothstep(0.20, 0.02, d) * tw * (1.0 - fk * 0.32);
        }
    }
    return s;
}

float mountainRidge(float x, float freq, float amp, float seed) {
    float h = 0.0;
    h += abs(sin(x * freq + seed)) * amp;
    h += abs(sin(x * freq * 2.13 + seed * 1.7)) * amp * 0.46;
    h += abs(sin(x * freq * 4.61 + seed * 2.9)) * amp * 0.20;
    h += abs(sin(x * freq * 9.30 + seed * 4.1)) * amp * 0.08;
    return h;
}

void main() {
    vec2 q = gl_FragCoord.xy / uRes;
    vec2 p = q - 0.5;
    p.x *= uRes.x / uRes.y;

    float horizon = 0.22;
    vec3 ro = vec3(0.0, 0.0, -6.4);
    vec3 rd = normalize(vec3(p.x * 1.18, (q.y - horizon) * 0.96, 0.95));
    float sway = sin(uTime * 0.038) * 0.14;
    rd.xz = mm2(sway) * rd.xz;

    vec3 skyTop = vec3(0.010, 0.016, 0.048);
    vec3 skyHor = vec3(0.022, 0.068, 0.125);
    vec3 col = mix(skyHor, skyTop, smoothstep(0.0, 0.65, max(rd.y, 0.0)));

    if (rd.y >= 0.0) {
        float st = polarStars(vec2(rd.x / (rd.z + 1.2), rd.y / (rd.z + 1.2)));
        col += vec3(0.86, 0.92, 1.0) * st * smoothstep(0.04, 0.22, rd.y) * 1.05;

        vec4 aur = auroraCurtains(ro, rd);
        col = col * (1.0 - clamp(aur.a * 0.58, 0.0, 0.68)) + aur.rgb;

        float mx = p.x * 1.9 + sway * 1.2;
        float farM = 0.026 + mountainRidge(mx + 1.4, 2.2, 0.068, 1.2);
        float nearM = 0.012 + mountainRidge(mx - 0.6, 3.1, 0.052, 3.8);
        if (rd.y < farM) {
            float rim = smoothstep(farM - 0.010, farM, rd.y);
            col = mix(vec3(0.014, 0.028, 0.052), col * 0.55 + vec3(0.06, 0.20, 0.22), rim * 0.46);
        }
        if (rd.y < nearM) {
            float rim2 = smoothstep(nearM - 0.007, nearM, rd.y);
            col = mix(vec3(0.007, 0.012, 0.024), vec3(0.05, 0.16, 0.18), rim2 * 0.44);
        }
    } else {
        vec3 rrd = rd;
        rrd.y = abs(rd.y);
        float depth = clamp(-rd.y * 4.5, 0.0, 1.0);
        float rip = sin(p.y * 155.0 + uTime * 2.4 + sin(p.x * 18.0 + uTime * 0.9) * 2.0) * (0.012 + depth * 0.022);
        rrd.x += rip;
        rrd = normalize(rrd);

        vec4 rAur = auroraCurtains(ro, rrd);
        vec3 waterBase = mix(vec3(0.016, 0.045, 0.078), vec3(0.006, 0.014, 0.028), depth);
        col = waterBase + rAur.rgb * (0.60 - depth * 0.24);
        float shim = smoothstep(0.75, 1.0, sin(p.y * 210.0 + uTime * 3.1 + p.x * 7.0));
        col += rAur.rgb * shim * 0.14;
        col *= smoothstep(0.0, 0.022, abs(rd.y));
    }

    col = col / (1.0 + col * 0.28);
    col = pow(max(col, vec3(0.0)), vec3(0.95));
    gl_FragColor = vec4(col, 1.0);
}
""",
            "matrix" to """#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform vec2 uRes;
uniform float uTime;
uniform vec3 uAcc1;
uniform vec3 uAcc2;
uniform float uLight;

uniform sampler2D uTex;

float hash11(float p) {
    p = fract(p * 0.1031);
    p *= p + 33.33;
    p *= p + p;
    return fract(p);
}

float hash21(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

vec3 sampleGlyph(vec2 gv, float idx) {
    float g = floor(mod(idx, 64.0));
    float gx = mod(g, 8.0);
    float gy = floor(g / 8.0);
    vec2 cellUv = clamp(gv, 0.02, 0.98);
    vec2 uv = (vec2(gx, gy) + cellUv) / 8.0;
    return texture2D(uTex, uv).rgb;
}

vec3 matrixLayer(vec2 uv, float cols, float speedMul, float density, float seed, float bright) {
    float aspect = uRes.y / max(uRes.x, 1.0);
    vec2 grid = vec2(cols, cols * aspect * 0.94);
    vec2 st = uv * grid;
    vec2 id = floor(st);
    vec2 gv = fract(st);

    float colR = hash11(id.x * 1.37 + seed);
    if (colR > density) return vec3(0.0);

    float colR2 = hash11(id.x * 3.91 + seed + 17.1);
    float colR3 = hash11(id.x * 7.13 + seed + 53.7);
    float period = 15.0 + floor(colR2 * 16.0);
    float spd = (0.14 + colR3 * 0.25) * speedMul;

    float phase = fract(id.y / period + uTime * spd + colR * 7.3);
    float tailLen = 0.46 + colR2 * 0.36;
    float head = smoothstep(0.075, 0.0, phase);
    float tail = pow(clamp(1.0 - phase / tailLen, 0.0, 1.0), 1.95) * step(phase, tailLen);

    float pulse = 0.82 + 0.18 * sin(uTime * (2.5 + colR3 * 3.0) + id.y * 0.6 + id.x);
    float inten = tail * pulse;
    if (inten + head < 0.008) return vec3(0.0);

    float cellSeed = hash21(id + seed);
    float flickRate = mix(0.6 + cellSeed * 2.2, 9.5, head);
    float tick = floor(uTime * flickRate + cellSeed * 23.0);
    float glyphIdx = floor(hash21(vec2(id.x + seed, id.y * 1.13 + tick * 0.37)) * 64.0);

    vec3 g = sampleGlyph(gv, glyphIdx);

    vec3 sharpCol = vec3(0.12, 0.98, 0.44) * g.r * inten;
    vec3 glowCol = vec3(0.04, 0.86, 0.35) * (g.g * 0.98 + g.b * 0.62) * (inten + head * 1.40);
    vec3 headCol = vec3(0.88, 1.00, 0.94) * (g.r * 1.38 + g.g * 0.85) * head;

    return (sharpCol + glowCol + headCol) * bright;
}

void main() {
    vec2 uv = gl_FragCoord.xy / uRes;
    vec3 col = mix(vec3(0.004, 0.015, 0.008), vec3(0.008, 0.036, 0.020), smoothstep(0.85, 0.15, length(uv - vec2(0.5, 0.48))));

    // 3 parallax 3D depth layers
    col += matrixLayer(uv + vec2(0.013, 0.0), 32.0, 0.72, 0.94, 11.3, 0.38);
    col += matrixLayer(uv + vec2(-0.007, 0.0), 19.5, 1.00, 0.88, 47.9, 0.84);
    col += matrixLayer(uv, 12.0, 1.26, 0.48, 93.1, 1.08);

    float scan = 0.96 + 0.04 * sin(gl_FragCoord.y * 2.1);
    col *= scan;
    float vig = 1.0 - 0.30 * dot(uv - 0.5, uv - 0.5) * 2.2;
    col *= clamp(vig, 0.58, 1.0);

    col = col / (1.0 + col * 0.28);
    gl_FragColor = vec4(col, 1.0);
}
""",
            "rain" to """#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform vec2 uRes;
uniform float uTime;
uniform vec3 uAcc1;
uniform vec3 uAcc2;
uniform float uLight;

float N11(float t) {
    return fract(sin(t * 12345.564) * 7658.76);
}

vec2 N22(vec2 p) {
    vec3 a = fract(p.xyx * vec3(123.34, 234.34, 345.65));
    a += dot(a, a + 34.45);
    return fract(vec2(a.x * a.y, a.y * a.z));
}

float bokehOrb(vec2 uv, vec2 pos, float rad, float blur) {
    float d = length(uv - pos);
    float r = rad * (0.46 + blur * 0.88);
    float soft = 0.022 + blur * r * 0.62;
    float disc = smoothstep(r + soft, r - soft * 0.55, d);
    float ring = smoothstep(r * 0.52, r * 0.92, d) * disc * (0.26 + 0.22 * (1.0 - blur));
    return (disc * 0.64 + ring) / (0.68 + blur * 1.08);
}

vec3 sampleCity(vec2 uv, float blur) {
    // Clamp sample coords smoothly so refraction never hits a dark edge
    vec2 p = vec2(clamp(uv.x, -0.55, 0.55), clamp(uv.y, 0.02, 0.98));
    vec3 skyTop = vec3(0.022, 0.044, 0.095);
    vec3 skyMid = vec3(0.058, 0.112, 0.195);
    vec3 street = vec3(0.028, 0.045, 0.078);
    float hor = 0.34;
    vec3 col = p.y > hor
        ? mix(skyMid, skyTop, smoothstep(hor, 0.95, p.y))
        : mix(skyMid * 0.78, street, smoothstep(hor, 0.0, p.y));

    // Soft blurred skyline
    float bx = floor((p.x + 1.0) * 10.0);
    float bh = hor + 0.05 + N11(bx * 7.3) * 0.13;
    float bMask = smoothstep(bh + 0.03 + blur * 0.06, bh - 0.02, p.y) * smoothstep(hor - 0.02, hor + 0.02, p.y);
    col = mix(col, vec3(0.020, 0.035, 0.062), bMask * 0.52);

    // Rich warm amber, crimson taillight, and cyan-cobalt night city bokeh orbs
    float drift = sin(uTime * 0.16) * 0.014;
    col += vec3(1.00, 0.66, 0.24) * bokehOrb(p, vec2(-0.26 + drift, 0.54), 0.120, blur) * 1.05;
    col += vec3(1.00, 0.78, 0.36) * bokehOrb(p, vec2( 0.24 - drift, 0.64), 0.135, blur) * 1.00;
    col += vec3(0.22, 0.74, 1.00) * bokehOrb(p, vec2(-0.06 + drift, 0.72), 0.145, blur) * 0.98;
    col += vec3(1.00, 0.26, 0.34) * bokehOrb(p, vec2( 0.16 + drift, 0.37), 0.110, blur) * 1.05;
    col += vec3(1.00, 0.30, 0.24) * bokehOrb(p, vec2(-0.18 - drift, 0.35), 0.100, blur) * 0.96;
    col += vec3(0.20, 0.85, 0.90) * bokehOrb(p, vec2( 0.32 + drift, 0.45), 0.105, blur) * 0.88;
    col += vec3(0.56, 0.44, 1.00) * bokehOrb(p, vec2(-0.32 - drift, 0.66), 0.125, blur) * 0.78;
    col += vec3(1.00, 0.72, 0.32) * bokehOrb(p, vec2( 0.04 - drift, 0.46), 0.090, blur) * 0.92;
    col += vec3(0.32, 0.66, 1.00) * bokehOrb(p, vec2(-0.20 + drift, 0.22), 0.115, blur) * 0.82;
    col += vec3(1.00, 0.58, 0.24) * bokehOrb(p, vec2( 0.22 - drift, 0.20), 0.125, blur) * 0.86;
    col += vec3(1.00, 0.32, 0.44) * bokehOrb(p, vec2(-0.02 + drift, 0.16), 0.095, blur) * 0.78;
    col += vec3(0.45, 0.82, 1.00) * bokehOrb(p, vec2( 0.08 + drift, 0.85), 0.120, blur) * 0.68;

    float roadGlow = smoothstep(hor, 0.0, p.y) * (0.45 + 0.55 * sin(p.x * 16.0 + uTime * 0.6));
    col += vec3(0.12, 0.16, 0.25) * roadGlow * 0.35;

    float flash = pow(max(sin(uTime * 0.52) * sin(uTime * 1.41 + 1.1) * sin(uTime * 2.3), 0.0), 14.0);
    col += vec3(0.30, 0.44, 0.70) * flash * smoothstep(0.25, 0.95, p.y) * 0.62;

    return col;
}

float staticDrops(vec2 uv, float t) {
    uv *= 30.0;
    vec2 id = floor(uv);
    uv = fract(uv) - 0.5;
    vec2 n = N22(id);
    vec2 p = (n - 0.5) * 0.64;
    float d = length(uv - p);
    float fade = smoothstep(0.025, 0.0, abs(fract(t * 0.04 + n.x) - 0.5) - 0.34);
    float dome = max(0.0, 1.0 - d / 0.27);
    return dome * dome * smoothstep(0.35, 0.95, fract(n.x * 10.0)) * (0.5 + 0.5 * fade);
}

// Returns vec3(smoothDomeHeight, dropMask, trailClearMask)
vec3 dropLayer(vec2 uv, float t) {
    vec2 UV = uv;
    uv.y += t * 0.58;
    vec2 a = vec2(5.5, 1.0);
    vec2 grid = a * 1.85;
    vec2 id = floor(uv * grid);
    float colShift = N11(id.x);
    uv.y += colShift;
    id = floor(uv * grid);
    vec2 n = N22(id);
    vec2 st = fract(uv * grid) - vec2(0.5, 0.0);

    float x = n.x - 0.5;
    float y = UV.y * 18.0;
    float wiggle = sin(y + sin(y));
    x += wiggle * (0.48 - abs(x)) * (n.y - 0.5);
    x *= 0.68;
    float ti = fract(t + n.y);
    y = (smoothstep(0.0, 0.85, ti) * smoothstep(1.0, 0.85, ti) - 0.5) * 0.86 + 0.5;
    vec2 p = vec2(x, y);

    // Smooth teardrop water dome
    vec2 dp = (st - p) * a.yx;
    dp.y *= 1.15;
    float d = length(dp);
    float mainDome = smoothstep(0.36, 0.0, d);
    float mainMask = smoothstep(0.35, 0.20, d);

    // Wet clear trail behind the falling drop
    float r = sqrt(smoothstep(1.0, y, st.y));
    float cd = abs(st.x - x);
    float trail = smoothstep(0.22 * r, 0.11 * r * r, cd);
    float trailFront = smoothstep(-0.02, 0.03, st.y - y);
    trail *= trailFront * r * r;

    // Residual micro-beads properly masked INSIDE the wet trail only!
    float subY = fract(UV.y * 11.0 + n.x * 5.0) - 0.5;
    float subD = length(vec2((st.x - x) * 1.4, subY * 0.42));
    float trailZone = smoothstep(0.20 * r, 0.04 * r, cd) * trailFront * r;
    float microDome = smoothstep(0.22, 0.0, subD) * trailZone * (0.45 + 0.55 * n.y);
    float microMask = smoothstep(0.21, 0.10, subD) * trailZone;

    float height = max(mainDome * mainDome, microDome * microDome * 0.72);
    float mask = clamp(mainMask + microMask * 0.85, 0.0, 1.0);
    return vec3(height, mask, trail);
}

vec3 dropsField(vec2 uv, float t) {
    float s = staticDrops(uv, t) * 0.58;
    vec3 m1 = dropLayer(uv, t * 0.22);
    vec3 m2 = dropLayer(uv * 1.58 + vec2(3.7, 1.9), t * 0.18);
    float h = max(max(m1.x, m2.x * 0.82), s * 0.65);
    float mask = clamp(max(max(m1.y, m2.y * 0.85), smoothstep(0.12, 0.45, s)), 0.0, 1.0);
    float trail = max(m1.z, m2.z * 0.82);
    return vec3(h, mask, trail);
}

void main() {
    vec2 q = gl_FragCoord.xy / uRes;
    vec2 uv = (gl_FragCoord.xy - 0.5 * uRes) / uRes.y;
    float t = uTime * 0.92;

    vec3 c = dropsField(uv, t);
    vec2 e = vec2(0.0028, 0.0);
    float hx = dropsField(uv + e, t).x;
    float hy = dropsField(uv + e.yx, t).x;
    // Smooth clamped optical lens normal
    vec2 n = clamp(vec2(hx - c.x, hy - c.x) * 4.5, vec2(-0.22), vec2(0.22));

    // Foggy condensation clears cleanly inside droplets and along their wet trails
    float fog = clamp(1.0 - max(c.z * 0.85, c.y), 0.0, 1.0);
    vec2 cityUv = vec2(uv.x, q.y) - n * 0.55;
    vec3 col = sampleCity(cityUv, fog);

    // Subtle internal glass brightness & cool specular rim highlight on droplets
    vec3 norm3 = normalize(vec3(n * 3.8, 0.55));
    float specTop = pow(max(dot(norm3, normalize(vec3(-0.35, 0.72, 0.60))), 0.0), 14.0);
    float rimBot = pow(max(dot(norm3, normalize(vec3(0.25, -0.78, 0.55))), 0.0), 8.0);
    col += vec3(0.82, 0.92, 1.0) * specTop * c.y * 0.58;
    col += vec3(1.00, 0.80, 0.55) * rimBot * c.y * 0.24;
    // Subtle dark glass meniscus ring around outer edge of big drops for crisp realism
    float edgeShadow = c.y * (1.0 - smoothstep(0.0, 0.28, c.x)) * 0.28;
    col *= 1.0 - edgeShadow;

    col *= 1.0 - 0.18 * dot(q - 0.5, q - 0.5) * 2.0;
    col = col / (1.0 + col * 0.24);
    gl_FragColor = vec4(col, 1.0);
}
""",
            "particles" to """#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform vec2 uRes;
uniform float uTime;
uniform vec3 uAcc1;
uniform vec3 uAcc2;
uniform float uLight;

float hash21(vec2 p) {
    p = fract(p * vec2(127.1, 311.7));
    p += dot(p, p + 34.345);
    return fract(p.x * p.y);
}

float noise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float fbm(vec2 p) {
    float v = 0.0;
    float a = 0.52;
    mat2 rot = mat2(0.80, 0.60, -0.60, 0.80);
    for (int i = 0; i < 3; i++) {
        v += a * noise(p);
        p = rot * p * 1.90 + vec2(11.3, 23.7);
        a *= 0.48;
    }
    return v;
}

void main() {
    vec2 uv = (gl_FragCoord.xy - 0.5 * uRes) / min(uRes.x, uRes.y);
    float t = uTime * 0.42;
    vec2 p = uv * 1.15;

    // Smooth domain-warped silk flow
    vec2 q = vec2(
        fbm(p + vec2(t * 0.14, -t * 0.09)),
        fbm(p + vec2(4.1, 1.9) + vec2(-t * 0.11, t * 0.12))
    );
    vec2 r = vec2(
        fbm(p + 2.2 * q + vec2(1.7, 5.2) + vec2(t * 0.10, t * 0.06)),
        fbm(p + 2.2 * q + vec2(6.3, 2.4) - vec2(t * 0.08, t * 0.10))
    );

    // Flowing luminous silk curtains / harmonic ribbons (broad sweeping curves like flagship live wallpapers)
    float w1 = sin(p.x * 2.1 - p.y * 1.45 + r.x * 4.2 + q.y * 2.0 + t * 0.55);
    float w2 = sin(p.x * 1.6 + p.y * 2.15 - r.y * 3.8 + q.x * 2.4 - t * 0.45);
    float w3 = sin((p.x + p.y) * 2.8 + (r.x - r.y) * 3.2 + t * 0.35);

    float band1 = pow(clamp(1.0 - abs(w1), 0.0, 1.0), 3.2);
    float band2 = pow(clamp(1.0 - abs(w2), 0.0, 1.0), 3.8);
    float band3 = pow(clamp(1.0 - abs(w3), 0.0, 1.0), 4.5);
    float silkFold = smoothstep(-0.6, 0.9, w1 * 0.55 + w2 * 0.45);

    // Rich harmonious palette anchored to user's accent color uAcc1
    vec3 secCol = mix(vec3(0.06, 0.78, 0.96), vec3(0.42, 0.36, 0.98), 0.42);
    // Blend secondary towards accent luminance so Monochrome & Coral/Amber stay harmonious
    vec3 cMain = max(uAcc1, vec3(0.18, 0.38, 0.78) * (1.0 - uLight) * 0.35);
    vec3 cGlow = mix(cMain, secCol, 0.40);
    vec3 cSpec = mix(cMain, vec3(0.92, 0.97, 1.0), 0.65);

    // Dark velvet obsidian + glowing liquid silk ribbons
    vec3 darkCol = mix(vec3(0.018, 0.024, 0.048), cMain * 0.36 + vec3(0.02, 0.03, 0.07), silkFold);
    darkCol += cMain * band1 * 0.72;
    darkCol += cGlow * band2 * 0.62;
    darkCol += cSpec * (band1 * band2 * 0.85 + band3 * 0.38);
    // Soft ambient radial depth glow
    float centerGlow = exp(-dot(uv * vec2(0.9, 0.7), uv * vec2(0.9, 0.7)) * 1.4);
    darkCol += cMain * centerGlow * 0.16;

    // Light pearlescent warm alabaster + soft tinted flowing silk ribbons
    vec3 lightCol = mix(vec3(0.92, 0.92, 0.91), mix(vec3(0.95, 0.96, 0.99), cMain, 0.24), silkFold);
    lightCol = mix(lightCol, mix(vec3(0.96, 0.98, 1.0), cMain, 0.40), band1 * 0.52);
    lightCol = mix(lightCol, mix(vec3(0.96, 0.97, 1.0), cGlow, 0.34), band2 * 0.42);
    lightCol = mix(lightCol, vec3(1.0), band3 * 0.38);

    vec3 col = mix(darkCol, lightCol, uLight);
    col = col / (1.0 + col * 0.24);
    gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
"""
        )
    }

    private val lock = Object()

    @Volatile private var mode: String = ""
    @Volatile private var accent1: Int = Color.parseColor("#3B82F6")
    @Volatile private var accent2: Int = Color.parseColor("#3B82F6")
    @Volatile private var isLight: Boolean = false
    @Volatile private var running: Boolean = true
    @Volatile private var viewVisible: Boolean = false
    @Volatile private var surfW: Int = 0
    @Volatile private var surfH: Int = 0
    @Volatile private var sizeDirty: Boolean = false

    private var renderThread: RenderThread? = null

    init {
        isOpaque = true
        surfaceTextureListener = this
    }

    fun configure(newMode: String, a1: Int, a2: Int, light: Boolean) {
        val normalized = if (FRAGMENT_SHADERS.containsKey(newMode)) newMode else ""
        synchronized(lock) {
            mode = normalized
            accent1 = a1
            accent2 = a2
            isLight = light
            viewVisible = normalized.isNotBlank()
            lock.notifyAll()
        }
        val targetVis = if (normalized.isBlank()) View.GONE else View.VISIBLE
        if (visibility != targetVis) {
            visibility = targetVis
        }
    }

    fun setRunning(active: Boolean) {
        synchronized(lock) {
            running = active
            lock.notifyAll()
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        synchronized(lock) {
            viewVisible = (visibility == View.VISIBLE) && mode.isNotBlank()
            lock.notifyAll()
        }
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        stopRenderThread()
        synchronized(lock) {
            surfW = width
            surfH = height
            sizeDirty = true
            viewVisible = (visibility == View.VISIBLE) && mode.isNotBlank()
        }
        val t = RenderThread(surface)
        renderThread = t
        t.start()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        synchronized(lock) {
            surfW = width
            surfH = height
            sizeDirty = true
            lock.notifyAll()
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        stopRenderThread()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    override fun onDetachedFromWindow() {
        stopRenderThread()
        super.onDetachedFromWindow()
    }

    private fun stopRenderThread() {
        val t = renderThread
        renderThread = null
        if (t != null) {
            t.requestStop()
            synchronized(lock) { lock.notifyAll() }
            try {
                t.join(450)
            } catch (_: InterruptedException) {}
        }
    }

    private data class GlProgram(
        val id: Int,
        val aPos: Int,
        val uRes: Int,
        val uTime: Int,
        val uAcc1: Int,
        val uAcc2: Int,
        val uLight: Int,
        val uTex: Int
    )

    private inner class RenderThread(
        private val surfaceTexture: SurfaceTexture
    ) : Thread("LiveBgGL") {

        @Volatile private var stopped = false

        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private val programs = HashMap<String, GlProgram>()
        private var glyphTexId: Int = 0
        private var quadBuffer: FloatBuffer? = null

        fun requestStop() {
            stopped = true
        }

        override fun run() {
            if (!initEgl()) {
                releaseEgl()
                return
            }
            val quad = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
            quadBuffer = ByteBuffer.allocateDirect(quad.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(quad)
                    position(0)
                }

            var elapsed = 12.4f
            var lastNs = System.nanoTime()
            val dimBuf = IntArray(1)

            try {
                while (!stopped) {
                    var curMode: String
                    var curA1: Int
                    var curA2: Int
                    var curLight: Boolean
                    var needResize: Boolean
                    var vw: Int
                    var vh: Int

                    synchronized(lock) {
                        while (!stopped && (!running || !viewVisible || mode.isBlank())) {
                            try {
                                lock.wait()
                            } catch (_: InterruptedException) {
                                break
                            }
                            lastNs = System.nanoTime()
                        }
                        if (stopped) return
                        curMode = mode
                        curA1 = accent1
                        curA2 = accent2
                        curLight = isLight
                        needResize = sizeDirty
                        sizeDirty = false
                        vw = surfW
                        vh = surfH
                    }

                    if (needResize && vw > 0 && vh > 0) {
                        applyScaledBufferSize(vw, vh)
                    }

                    val nowNs = System.nanoTime()
                    val dt = ((nowNs - lastNs) / 1_000_000_000.0f).coerceIn(0.001f, 0.05f)
                    lastNs = nowNs
                    elapsed += dt

                    val prog = getOrCompileProgram(curMode) ?: continue
                    if (curMode == "matrix" && glyphTexId == 0) {
                        glyphTexId = createMatrixGlyphTexture()
                    }

                    EGL14.eglQuerySurface(eglDisplay, eglSurface, EGL14.EGL_WIDTH, dimBuf, 0)
                    val gw = max(1, dimBuf[0])
                    EGL14.eglQuerySurface(eglDisplay, eglSurface, EGL14.EGL_HEIGHT, dimBuf, 0)
                    val gh = max(1, dimBuf[0])

                    GLES20.glViewport(0, 0, gw, gh)
                    GLES20.glUseProgram(prog.id)

                    val qb = quadBuffer ?: continue
                    qb.position(0)
                    GLES20.glEnableVertexAttribArray(prog.aPos)
                    GLES20.glVertexAttribPointer(prog.aPos, 2, GLES20.GL_FLOAT, false, 0, qb)

                    if (prog.uRes >= 0) GLES20.glUniform2f(prog.uRes, gw.toFloat(), gh.toFloat())
                    if (prog.uTime >= 0) GLES20.glUniform1f(prog.uTime, elapsed)
                    if (prog.uAcc1 >= 0) GLES20.glUniform3f(
                        prog.uAcc1,
                        Color.red(curA1) / 255f,
                        Color.green(curA1) / 255f,
                        Color.blue(curA1) / 255f
                    )
                    if (prog.uAcc2 >= 0) GLES20.glUniform3f(
                        prog.uAcc2,
                        Color.red(curA2) / 255f,
                        Color.green(curA2) / 255f,
                        Color.blue(curA2) / 255f
                    )
                    if (prog.uLight >= 0) GLES20.glUniform1f(prog.uLight, if (curLight) 1f else 0f)
                    if (prog.uTex >= 0 && glyphTexId != 0) {
                        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glyphTexId)
                        GLES20.glUniform1i(prog.uTex, 0)
                    }

                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    EGL14.eglSwapBuffers(eglDisplay, eglSurface)

                    val frameMs = (System.nanoTime() - nowNs) / 1_000_000L
                    val sleepMs = 24L - frameMs
                    if (sleepMs > 2L && !stopped) {
                        synchronized(lock) {
                            if (!stopped && running && viewVisible && mode.isNotBlank()) {
                                try {
                                    lock.wait(sleepMs)
                                } catch (_: InterruptedException) {}
                            }
                        }
                    }
                }
            } catch (_: Throwable) {
                // Изолируем ошибки GL-драйвера, чтобы никогда не ронять Activity
            } finally {
                releaseEgl()
            }
        }

        private fun applyScaledBufferSize(vw: Int, vh: Int) {
            val maxDim = max(vw, vh).toFloat()
            val scale = if (maxDim > 820f) 820f / maxDim else 1f
            val bw = max(180, (vw * scale).roundToInt())
            val bh = max(240, (vh * scale).roundToInt())
            try {
                surfaceTexture.setDefaultBufferSize(bw, bh)
            } catch (_: Throwable) {}
        }

        private fun initEgl(): Boolean {
            if (surfW > 0 && surfH > 0) {
                applyScaledBufferSize(surfW, surfH)
            }
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (eglDisplay == EGL14.EGL_NO_DISPLAY) return false
            val ver = IntArray(2)
            if (!EGL14.eglInitialize(eglDisplay, ver, 0, ver, 1)) return false

            val cfgAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(eglDisplay, cfgAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
                return false
            }
            val cfg = configs[0] ?: return false

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(eglDisplay, cfg, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (eglContext == EGL14.EGL_NO_CONTEXT) return false

            val surfAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, cfg, surfaceTexture, surfAttribs, 0)
            if (eglSurface == EGL14.EGL_NO_SURFACE) return false

            if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return false
            EGL14.eglSwapInterval(eglDisplay, 1)
            return true
        }

        private fun getOrCompileProgram(key: String): GlProgram? {
            programs[key]?.let { return it }
            val fsSrc = FRAGMENT_SHADERS[key] ?: return null
            val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
            if (vs == 0) return null
            val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
            if (fs == 0) {
                GLES20.glDeleteShader(vs)
                return null
            }
            val prog = GLES20.glCreateProgram()
            GLES20.glAttachShader(prog, vs)
            GLES20.glAttachShader(prog, fs)
            GLES20.glLinkProgram(prog)
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)

            val linkStatus = IntArray(1)
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
            if (linkStatus[0] == 0) {
                GLES20.glDeleteProgram(prog)
                return null
            }
            val entry = GlProgram(
                id = prog,
                aPos = GLES20.glGetAttribLocation(prog, "aPos"),
                uRes = GLES20.glGetUniformLocation(prog, "uRes"),
                uTime = GLES20.glGetUniformLocation(prog, "uTime"),
                uAcc1 = GLES20.glGetUniformLocation(prog, "uAcc1"),
                uAcc2 = GLES20.glGetUniformLocation(prog, "uAcc2"),
                uLight = GLES20.glGetUniformLocation(prog, "uLight"),
                uTex = GLES20.glGetUniformLocation(prog, "uTex")
            )
            programs[key] = entry
            return entry
        }

        private fun compileShader(type: Int, src: String): Int {
            val sh = GLES20.glCreateShader(type)
            if (sh == 0) return 0
            GLES20.glShaderSource(sh, src)
            GLES20.glCompileShader(sh)
            val status = IntArray(1)
            GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                GLES20.glDeleteShader(sh)
                return 0
            }
            return sh
        }

        /**
         * Генерирует атлас 512x512 (8x8 = 64 символа катаканы и цифр):
         * R = чёткий глиф, G = плотный оптический bloom, B = широкий фосфорный ореол.
         * Вертикальный переворот согласован с WebGL UNPACK_FLIP_Y_WEBGL.
         */
        private fun createMatrixGlyphTexture(): Int {
            val size = 512
            val cell = 64

            fun renderLayer(blurRadius: Float): IntArray {
                val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textAlign = Paint.Align.CENTER
                    textSize = 40f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    if (blurRadius > 0f) {
                        maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
                    }
                }
                val fm = paint.fontMetrics
                val yOff = -(fm.ascent + fm.descent) * 0.5f
                for (i in 0 until 64) {
                    val ch = MATRIX_ATLAS_CHARS[i % MATRIX_ATLAS_CHARS.length].toString()
                    val gx = i % 8
                    val gy = i / 8
                    val cx = gx * cell + cell * 0.5f
                    val cy = gy * cell + cell * 0.5f + yOff
                    canvas.save()
                    canvas.translate(cx, cy)
                    if (i % 3 != 0) canvas.scale(-1f, 1f)
                    canvas.drawText(ch, 0f, 0f, paint)
                    if (blurRadius > 0f) canvas.drawText(ch, 0f, 0f, paint)
                    canvas.restore()
                }
                val px = IntArray(size * size)
                bmp.getPixels(px, 0, size, 0, 0, size, size)
                bmp.recycle()
                return px
            }

            val sharp = renderLayer(0f)
            val glow1 = renderLayer(6f)
            val glow2 = renderLayer(14f)
            val packed = IntArray(size * size)
            for (y in 0 until size) {
                val srcRow = y * size
                val dstRow = (size - 1 - y) * size
                for (x in 0 until size) {
                    val sIdx = srcRow + x
                    val r = (sharp[sIdx] ushr 24) and 0xFF
                    val g = (glow1[sIdx] ushr 24) and 0xFF
                    val b = (glow2[sIdx] ushr 24) and 0xFF
                    packed[dstRow + x] = Color.argb(255, r, g, b)
                }
            }

            val atlasBmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            atlasBmp.setPixels(packed, 0, size, 0, 0, size, size)

            val texIds = IntArray(1)
            GLES20.glGenTextures(1, texIds, 0)
            val texId = texIds[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, atlasBmp, 0)
            atlasBmp.recycle()
            return texId
        }

        private fun releaseEgl() {
            try {
                if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT) {
                    for (p in programs.values) {
                        GLES20.glDeleteProgram(p.id)
                    }
                    programs.clear()
                    if (glyphTexId != 0) {
                        GLES20.glDeleteTextures(1, intArrayOf(glyphTexId), 0)
                        glyphTexId = 0
                    }
                    EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                }
                if (eglSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglDestroySurface(eglDisplay, eglSurface)
                    eglSurface = EGL14.EGL_NO_SURFACE
                }
                if (eglContext != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglDestroyContext(eglDisplay, eglContext)
                    eglContext = EGL14.EGL_NO_CONTEXT
                }
                if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglTerminate(eglDisplay)
                    eglDisplay = EGL14.EGL_NO_DISPLAY
                }
            } catch (_: Throwable) {}
        }
    }
}
