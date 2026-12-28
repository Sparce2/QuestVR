package com.example.questvr

object Shaders {
    private const val PRECISION = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
"""

    /** Céu procedural: gradiente, horizonte, montanhas, estrelas e piso em grade. */
    private const val SKY = """
uniform vec3 uTop;
uniform vec3 uBase;
uniform vec3 uGlow;
uniform vec4 uScene; // estrelas, montanhas, grade, iluminação
vec3 sky(vec3 d, float detail) {
    float h = d.y;
    vec3 c = mix(uBase, uTop, smoothstep(0.0,0.6,h));
    c += uGlow * exp(-abs(h)*9.0) * (0.6 + 0.4*max(0.0,-d.z));
    float a = atan(d.x, -d.z);
    float ridge = 0.07 + 0.035*sin(a*3.0) + 0.02*sin(a*7.0+1.7) + 0.008*sin(a*23.0);
    if (uScene.y > 0.5 && h > 0.0 && h < ridge) c = mix(uTop*1.6, c, 0.15 + 0.2*(1.0-h/ridge));
    if (detail > 0.5 && uScene.x > 0.5 && h > ridge*uScene.y) {
        vec3 g = floor(d*170.0);
        float n = fract(sin(dot(g, vec3(12.99,78.23,37.72))) * 4375.85);
        if (n > 0.9965) c += vec3(0.8) * (1.0 - smoothstep(0.15,0.45,length(fract(d*170.0)-0.5)));
    }
    if (h < 0.0) {
        c = mix(uBase*0.45, uTop*0.8, smoothstep(0.0,0.5,-h));
        vec2 p = d.xz / -h * 1.6;
        vec2 l = abs(fract(p) - 0.5);
        float line = smoothstep(0.47, 0.5, max(l.x, l.y));
        c += detail * uScene.z * (uGlow*0.6 + 0.08) * line * exp(-length(p)*0.18);
    }
    return c * uScene.w;
}
"""

    const val SKY_VS = """
attribute vec2 aPos;
uniform mat3 uInvRot;
uniform float uTan;
varying vec3 vDir;
void main() {
    vDir = uInvRot * vec3(aPos * uTan, -1.0);
    gl_Position = vec4(aPos, 0.0, 1.0);
}
"""
    val SKY_FS = PRECISION + SKY + """
varying vec3 vDir;
void main() { gl_FragColor = vec4(sky(normalize(vDir), 1.0), 1.0); }
"""

    const val PANEL_VS = """
attribute vec3 aPos;
attribute vec2 aUv;
uniform mat4 uMvp;
varying vec2 vUv;
varying vec3 vDir;
void main() {
    vUv = aUv;
    vDir = aPos;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

    /** Vidro fosco (céu sem detalhes + véu claro) com cantos arredondados. */
    fun panelFs(external: Boolean) =
        (if (external) "#extension GL_OES_EGL_image_external : require\n" else "") +
            PRECISION + SKY + """
uniform ${if (external) "samplerExternalOES" else "sampler2D"} uTex;
uniform mat4 uTexMatrix;
uniform vec2 uSize;
uniform float uRadius;
uniform float uGlass;
uniform vec4 uHover; // botão olhado: x0, y0, x1, y1
varying vec2 vUv;
varying vec3 vDir;
void main() {
    vec2 p = vUv * uSize - uSize * 0.5;
    float d = length(max(abs(p) - (uSize*0.5 - uRadius), 0.0)) - uRadius;
    float alpha = 1.0 - smoothstep(-1.5, 0.5, d);
""" + (if (external) """
    vec3 col = texture2D(uTex, (uTexMatrix * vec4(vUv.x, 1.0 - vUv.y, 0.0, 1.0)).xy).rgb;
""" else """
    vec3 col = mix(sky(normalize(vDir), 0.0), vec3(0.62,0.66,0.75), uGlass);
    vec4 t = texture2D(uTex, vUv);
    col = col * (1.0 - t.a) + t.rgb;
    if (uHover.z > uHover.x) {
        vec2 half_ = (uHover.zw - uHover.xy) * uSize * 0.5;
        vec2 q = vUv * uSize - (uHover.xy + uHover.zw) * uSize * 0.5;
        float rad = min(half_.x, half_.y) * 0.4;
        float e = length(max(abs(q) - (half_ - rad), 0.0)) - rad;
        float inside = 1.0 - smoothstep(-1.0, 1.0, e);
        col = mix(col, vec3(1.0), inside * 0.16);
        col = mix(col, vec3(1.0), inside * smoothstep(-7.0, -4.0, e) * 0.85);
    }
""") + """
    col += 0.22 * smoothstep(-4.0, -1.0, d) * (1.0 - vUv.y*0.6);
    gl_FragColor = vec4(col * alpha, alpha);
}
"""

    const val CURSOR_VS = """
attribute vec2 aPos;
uniform mat4 uMvp;
varying vec2 vP;
void main() { vP = aPos; gl_Position = uMvp * vec4(aPos, 0.0, 1.0); }
"""
    val CURSOR_FS = PRECISION + """
uniform float uProgress;
varying vec2 vP;
void main() {
    float r = length(vP);
    float dot_ = 1.0 - smoothstep(0.13, 0.19, r);
    float ring = smoothstep(0.62,0.68,r) * (1.0 - smoothstep(0.92,0.98,r));
    float ang = fract(atan(vP.x, vP.y) / 6.2831853);
    float filled = ring * step(ang, uProgress) * step(0.001, uProgress);
    float a = max(dot_, max(filled, ring * 0.25 * step(0.001, uProgress)));
    vec3 c = mix(vec3(1.0), vec3(0.2,0.65,1.0), filled);
    gl_FragColor = vec4(c * a, a);
}
"""

    const val LENS_VS = """
attribute vec2 aPos;
varying vec2 vUv;
void main() { vUv = aPos * 0.5 + 0.5; gl_Position = vec4(aPos, 0.0, 1.0); }
"""
    /** Pré-distorção em barril, centrada na lente de cada olho. Unidades em mm. */
    val LENS_FS = PRECISION + """
uniform sampler2D uTex;
uniform vec2 uViewMm;
uniform vec2 uCenterMm;
uniform float uScreenToLens;
uniform float uTan;
uniform vec2 uK;
varying vec2 vUv;
void main() {
    vec2 p = (vUv * uViewMm - uCenterMm) / uScreenToLens;
    float r2 = dot(p, p);
    vec2 t = 0.5 + p * (1.0 + uK.x*r2 + uK.y*r2*r2) / (2.0 * uTan);
    if (t.x < 0.0 || t.x > 1.0 || t.y < 0.0 || t.y > 1.0) gl_FragColor = vec4(0.0,0.0,0.0,1.0);
    else gl_FragColor = texture2D(uTex, t);
}
"""
}
