#version 300 es
#ifdef EXTERNAL_OES
#extension GL_OES_EGL_image_external_essl3 : require
uniform samplerExternalOES uTex;
#else
uniform sampler2D uTex;
#endif

precision highp float;

in vec2 vTex;
uniform sampler2D uLutTex;
uniform vec2 uTexelSize;
uniform float uLutSize;
uniform float uLutStrength;
uniform float uExposureGain;
uniform float uContrast;
uniform float uSaturation;
uniform float uWarmth;
uniform float uTint;
uniform float uSkinProtect;
uniform float uHighlightRolloff;
uniform float uShadowLift;
uniform float uSharpenAmount;
uniform float uClarity;
uniform float uVibrance;
uniform float uDitherStrength;
uniform float uBypass;

out vec4 fragColor;

float luma709(vec3 c) {
    return dot(c, vec3(0.2126, 0.7152, 0.0722));
}

// Smooth YCbCr skin-tone mask [0..1] protecting natural skin from forced casts/oversaturation.
float computeSkinMask(vec3 c) {
    float cb = -0.168736 * c.r - 0.331264 * c.g + 0.500000 * c.b + 0.5;
    float cr =  0.500000 * c.r - 0.418688 * c.g - 0.081312 * c.b + 0.5;
    float y = luma709(c);
    float mCb = smoothstep(0.30, 0.37, cb) * (1.0 - smoothstep(0.49, 0.54, cb));
    float mCr = smoothstep(0.51, 0.56, cr) * (1.0 - smoothstep(0.74, 0.82, cr));
    float mY  = smoothstep(0.08, 0.18, y) * (1.0 - smoothstep(0.88, 0.96, y));
    return clamp(mCb * mCr * mY, 0.0, 1.0);
}

// Trilinear 3D LUT lookup in horizontal 2D strip (width = N*N, height = N).
vec3 sampleLut3D(sampler2D lutTex, vec3 rgb, float n) {
    vec3 c = clamp(rgb, 0.0, 1.0);
    float maxIdx = n - 1.0;
    float blue = c.b * maxIdx;
    float b0 = floor(blue);
    float b1 = min(b0 + 1.0, maxIdx);
    float bFrac = blue - b0;

    float invW = 1.0 / (n * n);
    float invH = 1.0 / n;
    float uOffset = (c.r * maxIdx + 0.5) * invW;
    float v = (c.g * maxIdx + 0.5) * invH;

    vec3 slice0 = texture(lutTex, vec2(b0 * (1.0 / n) + uOffset, v)).rgb;
    vec3 slice1 = texture(lutTex, vec2(b1 * (1.0 / n) + uOffset, v)).rgb;
    return mix(slice0, slice1, bFrac);
}

void main() {
    vec4 src = texture(uTex, vTex);
    if (uBypass >= 0.5) {
        fragColor = src;
        return;
    }

    vec3 rgb = clamp(src.rgb, 0.0, 1.0);
    float skinMask = computeSkinMask(rgb) * clamp(uSkinProtect, 0.0, 1.0);

    // 1. Noise-gated optical unsharp mask & micro-clarity (resolution-normalized for distant subjects)
    vec2 ts = max(uTexelSize, vec2(1.0 / 4096.0));
    float minTs = min(ts.x, ts.y);
    if (uSharpenAmount > 0.01) {
        vec2 fine = ts * max(1.0, 0.00042 / minTs);
        float yC = luma709(rgb);
        float yN = (
            luma709(texture(uTex, clamp(vTex + vec2( fine.x, 0.0), 0.0, 1.0)).rgb) +
            luma709(texture(uTex, clamp(vTex + vec2(-fine.x, 0.0), 0.0, 1.0)).rgb) +
            luma709(texture(uTex, clamp(vTex + vec2(0.0,  fine.y), 0.0, 1.0)).rgb) +
            luma709(texture(uTex, clamp(vTex + vec2(0.0, -fine.y), 0.0, 1.0)).rgb)
        ) * 0.25;
        float detail = yC - yN;
        float coring = smoothstep(0.011, 0.032, abs(detail));
        float gain = uSharpenAmount * 0.72 * mix(1.0, 0.48, skinMask) * coring;
        rgb = clamp(rgb + vec3(clamp(detail * gain, -0.14, 0.14)), 0.0, 1.0);
    }

    if (uClarity > 0.01) {
        vec2 wide = ts * max(3.0, 0.0036 / minTs);
        float yC = luma709(rgb);
        float yW = (
            luma709(texture(uTex, clamp(vTex + vec2( wide.x,  wide.y), 0.0, 1.0)).rgb) +
            luma709(texture(uTex, clamp(vTex + vec2(-wide.x,  wide.y), 0.0, 1.0)).rgb) +
            luma709(texture(uTex, clamp(vTex + vec2( wide.x, -wide.y), 0.0, 1.0)).rgb) +
            luma709(texture(uTex, clamp(vTex + vec2(-wide.x, -wide.y), 0.0, 1.0)).rgb)
        ) * 0.25;
        float midDetail = yC - yW;
        float midCoring = smoothstep(0.015, 0.045, abs(midDetail));
        float cGain = uClarity * 0.55 * mix(1.0, 0.50, skinMask) * midCoring;
        rgb = clamp(rgb + vec3(clamp(midDetail * cGain, -0.10, 0.10)), 0.0, 1.0);
    }

    // 2. Scene-appropriate exposure, shadow lift & highlight-safe shoulder rolloff
    vec3 lin = pow(max(rgb, vec3(0.0)), vec3(2.2));
    lin *= exp2(clamp(uExposureGain, -1.2, 1.2));

    float yLin = luma709(lin);
    float lift = max(uShadowLift, 0.0) * smoothstep(0.32, 0.01, yLin) * smoothstep(0.002, 0.025, yLin);
    lin += vec3(lift * 0.14);

    float roll = clamp(uHighlightRolloff, 0.0, 1.0);
    if (roll > 0.01) {
        float yL = luma709(lin);
        float knee = 0.72;
        if (yL > knee) {
            float over = yL - knee;
            float compressed = knee + over / (1.0 + over * (0.85 * roll));
            lin *= (compressed / max(yL, 1e-4));
        }
    }
    rgb = clamp(pow(max(lin, vec3(0.0)), vec3(1.0 / 2.2)), 0.0, 1.0);

    // 3. Adaptive white balance (attenuated on protected skin)
    float wbScale = mix(1.0, 0.35, skinMask);
    vec3 wbShift = vec3(
        uWarmth * 0.085 - uTint * 0.025,
        uWarmth * 0.018 + uTint * 0.055,
        -uWarmth * 0.095 - uTint * 0.025
    ) * wbScale;
    float midGate = smoothstep(0.02, 0.15, luma709(rgb)) * (1.0 - smoothstep(0.86, 0.99, luma709(rgb)));
    rgb = clamp(rgb + wbShift * midGate, 0.0, 1.0);

    // 4. Luma-preserving S-curve contrast (gentler on skin)
    float cAmt = clamp(uContrast, -0.5, 0.8) * mix(1.0, 0.45, skinMask);
    if (abs(cAmt) > 0.005) {
        float y = luma709(rgb);
        float sY = y * y * (3.0 - 2.0 * y);
        float targetY = clamp(mix(y, sY, cAmt), 0.0, 1.0);
        rgb = clamp(rgb * (targetY / max(y, 1e-4)), 0.0, 1.0);
    }

    // 5. Semantic vibrance + saturation (skin-protected against over-saturation; full B&W desaturation)
    float yAfter = luma709(rgb);
    if (uSaturation <= -0.95) {
        rgb = vec3(yAfter);
    } else {
        float maxC = max(rgb.r, max(rgb.g, rgb.b));
        float minC = min(rgb.r, min(rgb.g, rgb.b));
        float chroma = maxC - minC;
        float vibBoost = uVibrance * (1.0 - smoothstep(0.18, 0.68, chroma)) * mix(1.0, 0.25, skinMask);
        float satBoost = (uSaturation < 0.0) ? uSaturation : (uSaturation * mix(1.0, 0.30, skinMask));
        rgb = clamp(mix(vec3(yAfter), rgb, 1.0 + satBoost + vibBoost), 0.0, 1.0);
    }

    // 6. 3D LUT (17^3 or 32^3) blended with skin protection
    float lutW = clamp(uLutStrength, 0.0, 1.0) * mix(1.0, 0.65, skinMask);
    if (lutW > 0.005 && uLutSize >= 4.0) {
        vec3 lutRgb = sampleLut3D(uLutTex, rgb, uLutSize);
        rgb = mix(rgb, lutRgb, lutW);
    }

    // 7. Optional subtle 8-bit dither on offscreen capture
    if (uDitherStrength > 0.001) {
        float noise = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) - 0.5;
        rgb = clamp(rgb + noise * (uDitherStrength / 255.0), 0.0, 1.0);
    }

    fragColor = vec4(rgb, src.a);
}
