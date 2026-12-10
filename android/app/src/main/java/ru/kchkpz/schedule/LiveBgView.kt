package ru.kchkpz.schedule

import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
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
 * 5 объёмных шейдеров: Космос (60 FPS параллакс + туманность + метеоры), Полярное сияние с отражением в воде,
 * Ночной 3D-Океан с полной луной, Альпийский Закат с облаками и озером и Жидкий шёлк (Неон).
 * Автоматически уходит в сон (0% CPU/GPU) при паузе или выключении живого фона.
 */
class LiveBgView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : TextureView(context, attrs), TextureView.SurfaceTextureListener {

    companion object {
        fun chromeBarColor(mode: String, light: Boolean): Int? = when (mode) {
            "ocean" -> Color.parseColor(if (light) "#E6F1FA" else "#020612")
            "sunset" -> Color.parseColor(if (light) "#F6EDF4" else "#0D0819")
            "stars" -> Color.parseColor(if (light) "#EBF0FA" else "#03040A")
            "aurora" -> Color.parseColor(if (light) "#E6F5F4" else "#020610")
            "particles" -> Color.parseColor(if (light) "#ECECE9" else "#06070D")
            else -> null
        }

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
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float fbm3(vec2 p) {
    float v = 0.0;
    float a = 0.52;
    mat2 rot = mat2(0.80, 0.60, -0.60, 0.80);
    v += a * vnoise(p); p = rot * p * 2.04 + vec2(17.1, 31.7); a *= 0.5;
    v += a * vnoise(p); p = rot * p * 2.02 + vec2(11.3, 23.9); a *= 0.5;
    v += a * vnoise(p);
    return v;
}

vec3 starColor(float h) {
    vec3 cool = vec3(0.66, 0.82, 1.00);
    vec3 white = vec3(0.96, 0.97, 1.00);
    vec3 warm = vec3(1.00, 0.86, 0.66);
    return h < 0.45 ? mix(cool, white, h / 0.45) : mix(white, warm, (h - 0.45) / 0.55);
}

vec3 starLayer(vec2 uv, float scale, float density, float t, float glintStrength) {
    vec2 p = uv * scale;
    vec2 gv = fract(p) - 0.5;
    vec2 id = floor(p);
    float n = hash21(id);
    if (n < density) return vec3(0.0);

    float h1 = fract(n * 34.57);
    float h2 = fract(n * 71.93);
    float h3 = fract(n * 19.13);
    vec2 offs = (vec2(h1, h2) - 0.5) * 0.52;
    vec2 dvec = gv - offs;
    float d2 = dot(dvec, dvec);
    float d = sqrt(d2);

    float tw = 0.62 + 0.38 * sin(t * (1.4 + h3 * 3.1) + n * 62.83);
    float size = 0.45 + 0.85 * fract(n * 113.1);
    float core = (0.0020 * size) / (d2 + 0.0005);
    float halo = exp(-d * 14.0) * 0.30 * size;

    float glint = 0.0;
    if (glintStrength > 0.0 && n > 0.945) {
        float gx = max(0.0, 1.0 - abs(dvec.x) * 34.0) * max(0.0, 1.0 - abs(dvec.y) * 5.0);
        float gy = max(0.0, 1.0 - abs(dvec.y) * 34.0) * max(0.0, 1.0 - abs(dvec.x) * 5.0);
        glint = (gx + gy) * glintStrength * smoothstep(0.945, 0.995, n);
    }

    float mask = smoothstep(0.23, 0.015, d);
    float lum = (core * 0.24 + halo + glint) * tw * mask;
    return starColor(h3) * lum;
}

float shootingStar(vec2 uv, float t) {
    float period = 7.5;
    float seg = floor(t / period);
    float ph = fract(t / period);
    if (ph > 0.16) return 0.0;
    float prog = ph / 0.16;
    float rnd = hash21(vec2(seg, 13.7));
    float rnd2 = hash21(vec2(seg, 47.3));

    vec2 startPos = vec2(-0.55 + rnd * 0.95, 0.25 + rnd2 * 0.45);
    vec2 vel = normalize(vec2(0.82, -0.46 - rnd * 0.18));
    vec2 head = startPos + vel * (prog * 1.15);

    vec2 rel = uv - head;
    float along = dot(rel, -vel);
    float perp = abs(dot(rel, vec2(-vel.y, vel.x)));

    float tailLen = 0.26;
    float inTail = smoothstep(0.0, 0.012, along) * smoothstep(tailLen, 0.0, along);
    float core = exp(-perp * 260.0) * inTail * (1.0 - along / tailLen);
    float tip = exp(-length(rel) * 55.0) * 0.85;
    float fadeEnv = sin(prog * 3.14159);
    return (core * 1.15 + tip) * fadeEnv;
}

void main() {
    vec2 q = gl_FragCoord.xy / uRes;
    vec2 uv = (gl_FragCoord.xy - 0.5 * uRes) / min(uRes.x, uRes.y);
    float t = mod(uTime, 3600.0);

    vec3 col = mix(vec3(0.010, 0.014, 0.036), vec3(0.022, 0.036, 0.088), clamp(q.y * 0.85 + 0.12, 0.0, 1.0));

    vec2 nebUv = uv * 1.65 + vec2(t * 0.008, -t * 0.005);
    float n1 = fbm3(nebUv);
    float n2 = fbm3(nebUv * 1.55 - vec2(t * 0.006, t * 0.004) + vec2(4.2, 8.7));
    float band = exp(-abs(uv.y - uv.x * 0.42 + 0.06) * 2.5);

    vec3 nebSapphire = vec3(0.045, 0.115, 0.290) * smoothstep(0.28, 0.86, n1) * (0.52 + 0.65 * band);
    vec3 nebViolet = vec3(0.145, 0.055, 0.245) * smoothstep(0.36, 0.90, n2) * (0.45 + 0.55 * band);
    vec3 nebGlow = mix(vec3(0.08, 0.16, 0.34), uAcc1 * 0.35 + vec3(0.06, 0.10, 0.22), 0.22) * (n1 * n2) * band * 0.72;
    col += nebSapphire + nebViolet + nebGlow;

    col += starLayer(uv + vec2(t * 0.0022, t * 0.0010), 23.0, 0.72, t * 0.85, 0.0) * 0.44;
    col += starLayer(uv + vec2(t * 0.0046, t * 0.0020) + vec2(7.3, 13.1), 15.0, 0.78, t * 1.0, 0.0) * 0.66;
    col += starLayer(uv + vec2(t * 0.0085, t * 0.0038) + vec2(21.7, 5.4), 9.6, 0.84, t * 1.15, 0.24) * 0.88;
    col += starLayer(uv + vec2(t * 0.0145, t * 0.0062) + vec2(41.2, 18.9), 5.6, 0.88, t * 1.3, 0.62) * 1.08;

    float meteor = shootingStar(uv, t);
    col += vec3(0.84, 0.93, 1.00) * meteor * 0.95;

    col = col / (1.0 + col * 0.32);
    col = max(col, vec3(0.008, 0.011, 0.028));
    if (uLight > 0.5) col = mix(col, vec3(0.92, 0.94, 0.99), 0.78);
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
    if (uLight > 0.5) col = mix(col, vec3(0.90, 0.96, 0.96), 0.76);
    gl_FragColor = vec4(col, 1.0);
}
""",
            "ocean" to """#ifdef GL_FRAGMENT_PRECISION_HIGH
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
    float a = 0.5;
    mat2 rot = mat2(0.80, 0.60, -0.60, 0.80);
    for (int i = 0; i < 4; i++) {
        v += a * noise(p);
        p = rot * p * 2.03 + vec2(17.1, 31.7);
        a *= 0.5;
    }
    return v;
}

// Choppy Seascape-style wave octave
float seaOctave(vec2 uv, float choppy) {
    uv += noise(uv) * 1.15;
    vec2 wv = 1.0 - abs(sin(uv));
    vec2 swv = abs(cos(uv));
    wv = mix(wv, swv, wv);
    return pow(max(1.0 - pow(max(wv.x * wv.y, 0.0001), 0.65), 0.0001), choppy);
}

float seaHeight(vec2 p, float t) {
    float freq = 0.34;
    float amp = 0.62;
    float choppy = 2.6;
    vec2 uv = p;
    uv.x *= 0.78;
    float h = 0.0;
    mat2 octM = mat2(1.60, 1.20, -1.20, 1.60);
    for (int i = 0; i < 4; i++) {
        float d = seaOctave((uv + vec2(0.0, t * 0.72)) * freq, choppy);
        d += seaOctave((uv - vec2(t * 0.38, t * 0.55)) * freq, choppy);
        h += d * amp;
        uv = octM * uv;
        freq *= 1.85;
        amp *= 0.26;
        choppy = mix(choppy, 1.0, 0.25);
    }
    return h;
}

float nightStars(vec2 uv) {
    float s = 0.0;
    for (int k = 0; k < 2; k++) {
        float fk = float(k);
        vec2 st = uv * (28.0 + fk * 26.0) + fk * 13.7;
        vec2 id = floor(st);
        vec2 gv = fract(st) - 0.5;
        float n = hash21(id + fk * 57.3);
        if (n > 0.93) {
            vec2 off = vec2(fract(n * 43.1) - 0.5, fract(n * 19.7) - 0.5) * 0.56;
            float d = length(gv - off);
            float tw = 0.55 + 0.45 * sin(uTime * (1.4 + n * 3.5) + n * 29.0);
            s += smoothstep(0.18, 0.02, d) * tw * (1.0 - fk * 0.35);
        }
    }
    return s;
}

vec3 renderSky(vec3 rd, vec3 moonDir, float t, bool withDetails) {
    float elev = clamp(rd.y, 0.0, 1.0);
    vec3 col = mix(vec3(0.045, 0.115, 0.215), vec3(0.008, 0.018, 0.048), pow(elev, 0.55));

    float md = max(dot(rd, moonDir), 0.0);
    // Atmospheric lunar scatter halo
    col += vec3(0.16, 0.30, 0.48) * pow(md, 7.0) * 0.65;
    col += vec3(0.55, 0.72, 0.95) * pow(md, 42.0) * 0.62;
    col += vec3(0.88, 0.94, 1.00) * pow(md, 220.0) * 0.85;

    if (withDetails) {
        // Crisp stars
        vec2 suv = rd.xz / max(rd.y + 0.35, 0.15);
        float st = nightStars(rd.xy * 1.4);
        col += vec3(0.84, 0.91, 1.0) * st * smoothstep(0.04, 0.26, rd.y) * 0.85;

        // Luminous full moon disc with subtle lunar maria craters
        float moonAng = acos(clamp(md, -1.0, 1.0));
        float moonR = 0.068;
        if (moonAng < moonR * 1.15) {
            float disc = smoothstep(moonR, moonR * 0.88, moonAng);
            vec2 mUv = (rd.xy - moonDir.xy) / moonR;
            float maria = fbm(mUv * 2.6 + vec2(3.1, 1.7));
            float limb = smoothstep(1.05, 0.15, length(mUv));
            vec3 moonCol = mix(vec3(0.72, 0.79, 0.88), vec3(0.98, 0.99, 1.00), smoothstep(0.32, 0.72, maria)) * (0.86 + 0.16 * limb);
            col = mix(col, moonCol, disc);
        }

        // Drifting moonlit night clouds
        vec2 cUv = rd.xz / max(rd.y + 0.18, 0.06) * 0.55;
        float cl = fbm(cUv + vec2(t * 0.022, t * 0.008));
        float cl2 = fbm(cUv * 1.9 - vec2(t * 0.015, 0.0));
        float cloudMask = smoothstep(0.46, 0.82, cl * 0.72 + cl2 * 0.35) * smoothstep(0.01, 0.22, rd.y) * smoothstep(0.88, 0.30, rd.y);
        vec3 cloudBase = vec3(0.025, 0.048, 0.088);
        vec3 cloudLit = vec3(0.44, 0.60, 0.80) * (0.28 + 0.95 * pow(md, 4.5));
        vec3 cloudCol = mix(cloudBase, cloudLit, smoothstep(0.28, 0.78, cl2) * 0.65 + pow(md, 6.0) * 0.55);
        col = mix(col, cloudCol, cloudMask * 0.72);
    }
    return col;
}

void main() {
    vec2 q = gl_FragCoord.xy / uRes;
    float horizon = 0.43;
    float sc = min(uRes.x, uRes.y);
    vec2 uv = (gl_FragCoord.xy - vec2(0.5 * uRes.x, horizon * uRes.y)) / sc;
    float t = uTime * 0.85;

    // Equal isotropic X/Y focal scale so the full moon is always a perfect circle on any screen ratio
    vec3 rd = normalize(vec3(uv.x * 0.88, uv.y * 0.88, 1.15));
    vec3 moonDir = normalize(vec3(0.11, 0.48, 1.15));

    vec3 col;
    if (rd.y >= 0.0) {
        col = renderSky(rd, moonDir, t, true);
    } else {
        // 3D ocean plane intersection
        float camH = 2.8;
        float dist = camH / max(-rd.y, 0.004);
        vec2 seaPos = rd.xz * dist;
        // Gently smooth normal sampling at distance to eliminate horizon shimmer artifacts
        float eps = 0.08 + dist * 0.014;
        float h = seaHeight(seaPos, t);
        float hx = seaHeight(seaPos + vec2(eps, 0.0), t);
        float hz = seaHeight(seaPos + vec2(0.0, eps), t);

        float distFade = exp(-dist * 0.022);
        vec3 N = normalize(vec3((h - hx) * (1.25 * distFade + 0.28), eps * 1.55, (h - hz) * (1.25 * distFade + 0.28)));

        float ndv = clamp(dot(N, -rd), 0.0, 1.0);
        float fresnel = 0.05 + 0.95 * pow(1.0 - ndv, 4.0);

        vec3 reflDir = reflect(rd, N);
        reflDir.y = max(reflDir.y, 0.01);
        vec3 reflSky = renderSky(reflDir, moonDir, t, false);

        // Abyssal ocean water + subtle teal subsurface scatter on wave crests
        vec3 deepWater = vec3(0.008, 0.032, 0.068);
        vec3 crestScatter = vec3(0.04, 0.22, 0.34) * smoothstep(0.6, 1.8, h) * (0.28 + 0.72 * pow(max(dot(rd, moonDir), 0.0), 4.0));
        vec3 waterCol = deepWater + crestScatter * 0.55;

        col = mix(waterCol, reflSky * 1.15, fresnel * 0.86);

        // Sparkling silver-cyan moonlight reflection trail dancing across rolling waves
        vec3 H = normalize(moonDir - rd);
        float specBroad = pow(max(dot(N, H), 0.0), 22.0);
        float specSharp = pow(max(dot(N, H), 0.0), 180.0);
        col += vec3(0.45, 0.68, 0.92) * specBroad * 0.52;
        col += vec3(0.95, 0.98, 1.00) * specSharp * 1.65;

        // Soft atmospheric horizon mist blending water smoothly into sky
        float fog = 1.0 - exp(-dist * 0.015);
        vec3 horCol = renderSky(normalize(vec3(rd.x, 0.005, rd.z)), moonDir, t, false);
        col = mix(col, horCol, clamp(fog, 0.0, 0.95));
    }

    col = col / (1.0 + col * 0.25);
    col = pow(max(col, vec3(0.0)), vec3(0.95));
    if (uLight > 0.5) col = mix(col, vec3(0.90, 0.95, 0.99), 0.76);
    gl_FragColor = vec4(col, 1.0);
}
""",
            "sunset" to """#ifdef GL_FRAGMENT_PRECISION_HIGH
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
    float a = 0.5;
    mat2 rot = mat2(0.80, 0.60, -0.60, 0.80);
    for (int i = 0; i < 4; i++) {
        v += a * noise(p);
        p = rot * p * 2.02 + vec2(11.7, 23.4);
        a *= 0.5;
    }
    return v;
}

float ridge(float x, float freq, float amp, float seed) {
    float h = 0.0;
    h += (1.0 - abs(sin(x * freq + seed))) * amp;
    h += (1.0 - abs(sin(x * freq * 2.17 + seed * 1.6))) * amp * 0.45;
    h += (1.0 - abs(sin(x * freq * 4.43 + seed * 2.9))) * amp * 0.20;
    h += (1.0 - abs(sin(x * freq * 8.91 + seed * 4.3))) * amp * 0.08;
    return h;
}

float twilightStars(vec2 uv, float t) {
    vec2 st = uv * 28.0;
    vec2 id = floor(st);
    vec2 gv = fract(st) - 0.5;
    float n = hash21(id + 17.3);
    if (n < 0.945) return 0.0;
    vec2 off = vec2(fract(n * 43.1) - 0.5, fract(n * 19.7) - 0.5) * 0.55;
    float d = length(gv - off);
    float tw = 0.55 + 0.45 * sin(t * (1.2 + n * 3.0) + n * 31.0);
    return smoothstep(0.18, 0.02, d) * tw;
}

vec3 sunsetSky(vec3 rd, vec3 sunDir, float t, bool withDetails) {
    float elev = clamp(rd.y, 0.0, 1.0);
    vec3 colHor = vec3(0.96, 0.43, 0.17);
    vec3 colMid = vec3(0.42, 0.14, 0.30);
    vec3 colTop = vec3(0.052, 0.036, 0.118);

    vec3 col = mix(colHor, colMid, smoothstep(0.0, 0.24, elev));
    col = mix(col, colTop, smoothstep(0.16, 0.72, elev));

    float sd = max(dot(rd, sunDir), 0.0);
    // Warm golden-hour atmospheric Mie scattering
    col += vec3(0.98, 0.46, 0.14) * pow(sd, 4.0) * 0.46;
    col += vec3(1.00, 0.74, 0.32) * pow(sd, 24.0) * 0.65;
    col += vec3(1.00, 0.93, 0.74) * pow(sd, 160.0) * 0.85;

    if (withDetails) {
        // Soft first twilight stars near the zenith
        float st = twilightStars(rd.xy * 1.4, t);
        col += vec3(1.0, 0.93, 0.88) * st * smoothstep(0.28, 0.62, elev) * 0.65;

        // Crisp round setting sun disc
        float sunAng = acos(clamp(sd, -1.0, 1.0));
        float sunR = 0.072;
        if (sunAng < sunR * 1.25) {
            float disc = smoothstep(sunR, sunR * 0.84, sunAng);
            vec3 sunCore = mix(vec3(1.00, 0.82, 0.46), vec3(1.00, 0.98, 0.90), smoothstep(sunR, 0.0, sunAng));
            col = mix(col, sunCore * 1.28, disc);
        }

        // Drifting golden-hour sunlit cumulus clouds with warm underside rim lighting
        vec2 cUv = rd.xz / max(rd.y + 0.15, 0.055) * 0.46;
        vec2 drift = vec2(t * 0.020, t * 0.006);
        float c1 = fbm(cUv + drift);
        float c2 = fbm(cUv * 2.05 - drift * 0.75 + vec2(4.2, 1.9));
        float density = smoothstep(0.45, 0.82, c1 * 0.70 + c2 * 0.36);
        float fadeMask = smoothstep(0.02, 0.18, rd.y) * smoothstep(0.86, 0.28, rd.y);
        float cloud = density * fadeMask;

        // Directional offset toward sun for glowing golden rims
        vec2 toSun = normalize(sunDir.xz - rd.xz + vec2(0.0001)) * 0.14;
        float cSun = fbm(cUv + drift + toSun);
        float rim = clamp((c1 - cSun) * 2.4 + 0.45, 0.0, 1.0);

        vec3 cloudShadow = mix(vec3(0.16, 0.08, 0.19), vec3(0.32, 0.14, 0.24), pow(sd, 2.5));
        vec3 cloudGold = mix(vec3(0.95, 0.46, 0.22), vec3(1.00, 0.86, 0.56), pow(sd, 3.5));
        vec3 cloudCol = mix(cloudShadow, cloudGold, clamp(rim * 0.72 + pow(sd, 4.0) * 0.55, 0.0, 1.0));
        col = mix(col, cloudCol, cloud * 0.84);
    }
    return col;
}

vec3 renderSceneAbove(vec3 rd, vec3 sunDir, float t, bool withDetails) {
    vec3 col = sunsetSky(rd, sunDir, t, withDetails);
    float sd = max(dot(rd, sunDir), 0.0);

    // 3-layer alpine mountain silhouettes with low saddle pass under the setting sun
    float mx = rd.x / max(rd.z, 0.2);
    float saddle = 1.0 - 0.52 * exp(-pow((mx - 0.07) * 2.2, 2.0));
    float farM = (0.048 + ridge(mx * 1.85 + 0.6, 1.8, 0.095, 1.4)) * saddle;
    float midM = (0.024 + ridge(mx * 2.35 - 0.9, 2.3, 0.068, 3.7)) * (0.68 + 0.32 * saddle);
    float nearM = 0.008 + ridge(mx * 3.10 + 1.5, 2.8, 0.036, 6.2) * (0.75 + 0.25 * saddle);

    if (rd.y < farM) {
        float edge = smoothstep(farM - 0.012, farM, rd.y);
        float valleyMist = smoothstep(farM, 0.0, rd.y) * 0.35;
        vec3 farCol = mix(vec3(0.24, 0.11, 0.23), vec3(0.76, 0.36, 0.24), valleyMist + pow(sd, 5.0) * 0.42);
        farCol += vec3(1.00, 0.70, 0.36) * edge * (0.28 + 0.65 * pow(sd, 4.0));
        col = farCol;
    }
    if (rd.y < midM) {
        float edge = smoothstep(midM - 0.008, midM, rd.y);
        float mist = smoothstep(midM, 0.0, rd.y) * 0.24;
        vec3 midCol = mix(vec3(0.11, 0.055, 0.135), vec3(0.36, 0.16, 0.22), mist + pow(sd, 6.0) * 0.22);
        midCol += vec3(0.98, 0.56, 0.28) * edge * (0.18 + 0.48 * pow(sd, 5.0));
        col = midCol;
    }
    if (rd.y < nearM) {
        float edge = smoothstep(nearM - 0.005, nearM, rd.y);
        vec3 nearCol = vec3(0.045, 0.026, 0.068);
        nearCol += vec3(0.65, 0.30, 0.20) * edge * (0.12 + 0.30 * pow(sd, 6.0));
        col = nearCol;
    }
    return col;
}

void main() {
    float horizon = 0.34;
    float sc = min(uRes.x, uRes.y);
    vec2 uv = (gl_FragCoord.xy - vec2(0.5 * uRes.x, horizon * uRes.y)) / sc;
    float t = uTime * 0.75;

    // Isotropic scaling so the setting sun is always a perfect circle on any phone ratio
    vec3 rd = normalize(vec3(uv.x * 0.90, uv.y * 0.90, 1.15));
    vec3 sunDir = normalize(vec3(0.08, 0.26, 1.15));

    vec3 col;
    if (rd.y >= 0.0) {
        col = renderSceneAbove(rd, sunDir, t, true);
    } else {
        // Calm evening alpine lake reflecting sunset sky, mountains, and liquid-gold sun shimmer
        float dist = 1.65 / max(-rd.y, 0.0045);
        vec2 wp = rd.xz * dist;
        float r1 = sin(wp.y * 4.2 + t * 1.85 + noise(wp * 0.65) * 3.5);
        float r2 = sin(wp.y * 9.5 - t * 2.40 + wp.x * 2.2);
        float distFade = exp(-dist * 0.026);
        float nx = (r1 * 0.026 + r2 * 0.012) * distFade;
        float nz = (r1 * 0.048 + r2 * 0.024) * distFade;
        vec3 N = normalize(vec3(nx, 1.0, nz));

        vec3 reflRd = reflect(rd, N);
        reflRd.y = max(abs(reflRd.y), 0.004);
        vec3 reflCol = renderSceneAbove(reflRd, sunDir, t, false);

        float ndv = clamp(dot(N, -rd), 0.0, 1.0);
        float fresnel = 0.22 + 0.78 * pow(1.0 - ndv, 3.2);
        vec3 lakeDeep = vec3(0.055, 0.028, 0.082);
        col = mix(lakeDeep, reflCol * 0.88, fresnel);

        // Shimmering molten-gold sun path across the lake ripples
        vec3 H = normalize(sunDir - rd);
        float specBroad = pow(max(dot(N, H), 0.0), 18.0);
        float specSharp = pow(max(dot(N, H), 0.0), 140.0);
        float rippleMod = 0.60 + 0.40 * smoothstep(-0.2, 0.9, r1 * 0.6 + r2 * 0.4);
        col += vec3(0.98, 0.48, 0.16) * specBroad * 0.48 * rippleMod;
        col += vec3(1.00, 0.88, 0.56) * specSharp * 1.45 * rippleMod;

        // Soft dusk horizon blend
        float fog = 1.0 - exp(-dist * 0.014);
        vec3 horGlow = vec3(0.38, 0.16, 0.22);
        col = mix(col, horGlow, clamp(fog * 0.55, 0.0, 0.65));
        // Gentle darkening toward bottom navigation dock
        col *= mix(0.68, 1.0, smoothstep(-0.42, -0.02, rd.y));
    }

    col = col / (1.0 + col * 0.26);
    col = pow(max(col, vec3(0.0)), vec3(0.94));
    if (uLight > 0.5) col = mix(col, vec3(0.97, 0.93, 0.95), 0.74);
    gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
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

    vec2 q = vec2(
        fbm(p + vec2(t * 0.14, -t * 0.09)),
        fbm(p + vec2(4.1, 1.9) + vec2(-t * 0.11, t * 0.12))
    );
    vec2 r = vec2(
        fbm(p + 2.2 * q + vec2(1.7, 5.2) + vec2(t * 0.10, t * 0.06)),
        fbm(p + 2.2 * q + vec2(6.3, 2.4) - vec2(t * 0.08, t * 0.10))
    );

    float w1 = sin(p.x * 2.1 - p.y * 1.45 + r.x * 4.2 + q.y * 2.0 + t * 0.55);
    float w2 = sin(p.x * 1.6 + p.y * 2.15 - r.y * 3.8 + q.x * 2.4 - t * 0.45);
    float w3 = sin((p.x + p.y) * 2.8 + (r.x - r.y) * 3.2 + t * 0.35);

    float band1 = pow(clamp(1.0 - abs(w1), 0.0, 1.0), 3.2);
    float band2 = pow(clamp(1.0 - abs(w2), 0.0, 1.0), 3.8);
    float band3 = pow(clamp(1.0 - abs(w3), 0.0, 1.0), 4.5);
    float silkFold = smoothstep(-0.6, 0.9, w1 * 0.55 + w2 * 0.45);

    vec3 secCol = mix(vec3(0.06, 0.78, 0.96), vec3(0.42, 0.36, 0.98), 0.42);
    vec3 cMain = max(uAcc1, vec3(0.18, 0.38, 0.78) * (1.0 - uLight) * 0.35);
    vec3 cGlow = mix(cMain, secCol, 0.40);
    vec3 cSpec = mix(cMain, vec3(0.92, 0.97, 1.0), 0.65);

    vec3 darkCol = mix(vec3(0.018, 0.024, 0.048), cMain * 0.36 + vec3(0.02, 0.03, 0.07), silkFold);
    darkCol += cMain * band1 * 0.72;
    darkCol += cGlow * band2 * 0.62;
    darkCol += cSpec * (band1 * band2 * 0.85 + band3 * 0.38);
    float centerGlow = exp(-dot(uv * vec2(0.9, 0.7), uv * vec2(0.9, 0.7)) * 1.4);
    darkCol += cMain * centerGlow * 0.16;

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
        val uLight: Int
    )

    private inner class RenderThread(
        private val surfaceTexture: SurfaceTexture
    ) : Thread("LiveBgGL") {

        @Volatile private var stopped = false

        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private val programs = HashMap<String, GlProgram>()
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

                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    EGL14.eglSwapBuffers(eglDisplay, eglSurface)

                    val frameMs = (System.nanoTime() - nowNs) / 1_000_000L
                    val targetMs = if (curMode == "stars") 16L else 24L
                    val sleepMs = targetMs - frameMs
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
            val scale = if (maxDim > 720f) 720f / maxDim else 1f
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
                uLight = GLES20.glGetUniformLocation(prog, "uLight")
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

        private fun releaseEgl() {
            try {
                if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT) {
                    for (p in programs.values) {
                        GLES20.glDeleteProgram(p.id)
                    }
                    programs.clear()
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
