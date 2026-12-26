#version 330
//? if renderpearl {
/*#extension GL_ARB_separate_shader_objects : require
*/
//?}

uniform sampler2D InSampler;

layout(std140) uniform HdrParameters {
    float PaperWhite;
    float PeakBrightness;
    int TransferFunction;
};

//? if renderpearl {
/*layout(location = 0)
*///?}
in vec2 texCoord;
//? if renderpearl {
/*layout(location = 0)
*///?}
out vec4 fragColor;

const float PQ_M1 = 2610.0 / 16384.0;
const float PQ_M2 = 2523.0 / 32.0;
const float PQ_C1 = 3424.0 / 4096.0;
const float PQ_C2 = 2413.0 / 128.0;
const float PQ_C3 = 2392.0 / 128.0;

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

const mat3 BT709_TO_BT2020 = mat3(
    vec3(0.6274039149, 0.0690972880, 0.0163914394),
    vec3(0.3292830288, 0.9195404053, 0.0880133063),
    vec3(0.0433130674, 0.0113623152, 0.8955952525)
);

vec3 srgbDecode(vec3 color) {
    vec3 signColor = sign(color);
    vec3 absoluteColor = abs(color);
    vec3 linear = mix(
        pow((absoluteColor + vec3(0.055)) / vec3(1.055), vec3(2.4)),
        absoluteColor / vec3(12.92),
        lessThan(absoluteColor, vec3(0.04045))
    );
    return linear * signColor;
}

vec3 pqEncode(vec3 color) {
    // SDR white (1.0) becomes paper white. Highlights stop at the peak.
    vec3 normalized = clamp(color * PaperWhite, 0.0, PeakBrightness) / 10000.0;
    vec3 power = pow(normalized, vec3(PQ_M1));
    vec3 pq = (vec3(PQ_C1) + vec3(PQ_C2) * power) / (vec3(1.0) + vec3(PQ_C3) * power);
    return clamp(pow(pq, vec3(PQ_M2)), 0.0, 1.0);
}

void main() {
    vec4 color = texture(InSampler, texCoord);
    vec3 linear = BT709_TO_BT2020 * srgbDecode(color.rgb);
    
    // Select transfer function based on uniform (11 = PQ, 12 = S-Log3)
    // Default to PQ for backwards compatibility
    if (TransferFunction == 12)
        color.rgb = slog3(linear);
    else
        color.rgb = pqEncode(linear);
    
    fragColor = color;
}
