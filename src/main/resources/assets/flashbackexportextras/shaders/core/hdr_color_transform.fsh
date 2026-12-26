#version 330

uniform sampler2D InSampler;
uniform float PaperWhite;
uniform float PeakBrightness;
uniform float EotfEmulate;
uniform int Primaries;
uniform int TransferFunction;

in vec2 texCoord;

out vec4 fragColor;

// === PQ (ST.2084) constants ===
const float PQ_M1 = 2610.0/4096 * 1.0/4;
const float PQ_M2 = 2523.0/4096 * 128;
const float PQ_C1 = 3424.0/4096;
const float PQ_C2 = 2413.0/4096 * 32;
const float PQ_C3 = 2392.0/4096 * 32;

// Sony S-Log3, scene-referred: 0.18 is mid grey. SDR white (1.0) is placed at
// 0.9, a 90% reflectance white. Code 1.0 is reached near 42x SDR white.
const float SLOG3_WHITE = 0.9;
const float SLOG3_CUT = 0.01125;

vec3 slog3(vec3 color) {
    vec3 x = color * SLOG3_WHITE;
    // GLSL has no log10. 261.5 / log2(10) = 78.719344
    vec3 curve = (420.0 + log2((max(x, vec3(SLOG3_CUT)) + 0.01) / 0.19) * 78.719344) / 1023.0;
    // Linear toe. Black is code 95, and slightly negative light stays finite.
    vec3 toe = (x * (171.2102946929 - 95.0) / SLOG3_CUT + 95.0) / 1023.0;
    return clamp(mix(curve, toe, lessThan(x, vec3(SLOG3_CUT))), 0.0, 1.0);
}

// === BT.709 → BT.2020 gamut conversion matrix ===
const mat3 BT709_TO_BT2020_MAT = mat3(
    vec3(0.6274039149284363, 0.06909728795289993, 0.0163914393633604),
    vec3(0.3292830288410187, 0.9195404052734375, 0.08801330626010895),
    vec3(0.04331306740641594, 0.01136231515556574, 0.8955952525138855));

vec3 sRGB_DecodeSafe(vec3 c) {
    vec3 s = sign(c);
    c = abs(c);
    bvec3 cutoff = lessThan(c, vec3(0.04045));
    vec3 higher = pow((c + vec3(0.055)) / vec3(1.055), vec3(2.4));
    vec3 lower = c / vec3(12.92);
    return mix(higher, lower, cutoff) * s;
}

vec3 PQ_Encode(vec3 c) {
    // SDR white (1.0) becomes paper white. Highlights stop at the peak, and out of
    // gamut negatives at zero, where pow() is undefined.
    c = clamp(c * PaperWhite, 0.0, PeakBrightness) / 10000.0;
    c = pow(c, vec3(PQ_M1));
    c = (vec3(PQ_C1) + vec3(PQ_C2) * c) / (vec3(1.0) + vec3(PQ_C3) * c);
    return clamp(pow(c, vec3(PQ_M2)), 0.0, 1.0);
}

void main() {
    vec4 color = texture(InSampler, texCoord);

    // Step 1: sRGB decode (reverse the scRGB-nl transfer)
    color.rgb = sRGB_DecodeSafe(color.rgb);

    // Step 2: Gamut conversion to BT.2020
    if (Primaries == 6)
        color.rgb = BT709_TO_BT2020_MAT * color.rgb;

    // Step 3: Transfer function encoding
    if (TransferFunction == 11)
        color.rgb = PQ_Encode(color.rgb);
    else if (TransferFunction == 12)
        color.rgb = slog3(color.rgb);

    fragColor = color;
}
