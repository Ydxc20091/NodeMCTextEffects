#version 330

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>
#moj_import <minecraft:sample_lightmap.glsl>

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV2;

uniform sampler2D Sampler2;

out float sphericalVertexDistance;
out float cylindricalVertexDistance;
out vec4 vertexColor;
out vec2 texCoord0;

// rpai-merge:begin vertex-declarations v1
out vec4 rawColor;
out vec4 rtxA0;
out vec4 rtxA2;
out vec4 rtxW;
flat out vec3 rtxFlat;
flat out vec4 rtxGlyph;
flat out float rtxGlyphDensity;
uniform sampler2D Sampler0;
// rpai-merge:end vertex-declarations
// rpai-merge:begin vertex-vanilla v1
// #moj_import <minecraft:fog.glsl>
// #moj_import <minecraft:dynamictransforms.glsl>
// #moj_import <minecraft:projection.glsl>
// #moj_import <minecraft:sample_lightmap.glsl>
// in vec3 Position;
// in vec4 Color;
// in vec2 UV0;
// in ivec2 UV2;
// uniform sampler2D Sampler2;
// out float sphericalVertexDistance;
// out float cylindricalVertexDistance;
// out vec4 vertexColor;
// out vec2 texCoord0;
// rpai-merge:end vertex-vanilla

void rpe_vertex_main() {
// rpai-merge:begin vertex-prologue v1
    // Un-multiplied, for the gate. See patch.ts.
    rawColor = Color;
// rpai-merge:end vertex-prologue
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);

    sphericalVertexDistance = fog_spherical_distance(Position);
    cylindricalVertexDistance = fog_cylindrical_distance(Position);
    vertexColor = Color * sample_lightmap(Sampler2, UV2);
    texCoord0 = UV0;
}

// rpai-merge:begin vertex-epilogue v1
// rpai-merge:renames main rpe_vertex_main
@@RPE_TEXT_EFFECT_PADS@@
// Grows a glyph's quad by RTX_PAD_SCALE GUI units per letter-pixel of room: a
// glyph is drawn at whatever scale its text is (four for a title), and a
// vertex cannot see the other corners to measure it. The fragment stage
// throws away what the effect did not ask for.
const float RTX_PAD_SCALE = 4.0;

// How wide the inked part of this corner's letter is, read off the atlas.
// Assumes an 8x8 cell, which the game's default font has.
// ql-glyph:begin v1
// QLG v1: transparent corner metadata written by the CE Dialog exporter.
// Ordinary bitmap fonts retain the original path; only marked independent
// Unicode glyphs use their actual ink rectangle instead of an 8x8 cell.
ivec4 rtx_glyph_pixel(ivec2 p) {
    return ivec4(round(texelFetch(Sampler0, p, 0) * 255.0));
}
vec4 rtx_glyph_bounds(int corner) {
    ivec2 atlas = textureSize(Sampler0, 0);
    ivec2 at = ivec2(floor(UV0 * vec2(atlas)));
    int direction = corner >= 2 ? -1 : 1;
    if (any(lessThan(at + ivec2(min(0, direction * 3), 0), ivec2(0)))
        || any(greaterThanEqual(at + ivec2(max(0, direction * 3), 0), atlas))) return vec4(-1.0);
    ivec4 mark = ivec4(81, 76, 71, 0);
    if (any(notEqual(rtx_glyph_pixel(at), mark))) return vec4(-1.0);
    ivec4 dimensions = rtx_glyph_pixel(at + ivec2(direction, 0));
    ivec4 ink = rtx_glyph_pixel(at + ivec2(direction * 2, 0));
    ivec4 style = rtx_glyph_pixel(at + ivec2(direction * 3, 0));
    ivec2 size = dimensions.xy + 1;
    ivec4 bounds = ivec4(ink.xy, ink.z + 1, style.x + 1);
    ivec2 origin = at - ivec2(corner >= 2 ? size.x - 1 : 0, (corner == 1 || corner == 2) ? size.y - 1 : 0);
    if (dimensions.z < 1 || dimensions.z > 2 || dimensions.a != 0 || ink.a != 0 || style.a != 0 || style.y != 0 || style.z != 1
        || any(lessThan(size, ivec2(8, 2))) || any(greaterThan(size, ivec2(256)))
        || any(lessThan(bounds.xy, ivec2(0))) || any(greaterThan(bounds.xy + bounds.zw, size))
        || any(lessThan(origin, ivec2(0))) || any(greaterThan(origin + size, atlas))) return vec4(-1.0);
    for (int i = 0; i < 4; i++) {
        int signX = i >= 2 ? -1 : 1;
        ivec2 position = origin + ivec2(i >= 2 ? size.x - 1 : 0, (i == 1 || i == 2) ? size.y - 1 : 0);
        if (any(notEqual(rtx_glyph_pixel(position), mark))
            || any(notEqual(rtx_glyph_pixel(position + ivec2(signX, 0)), dimensions))
            || any(notEqual(rtx_glyph_pixel(position + ivec2(signX * 2, 0)), ink))
            || any(notEqual(rtx_glyph_pixel(position + ivec2(signX * 3, 0)), style))) return vec4(-1.0);
    }
    rtxGlyphDensity = float(dimensions.z);
    return vec4(bounds);
}
// ql-glyph:end

float rtx_ink_width(int corner) {
    vec2 atlas = vec2(textureSize(Sampler0, 0));
    vec2 cell = vec2(8.0) / atlas;
    vec2 topLeft = UV0 - vec2(corner >= 2 ? cell.x : 0.0, (corner == 1 || corner == 2) ? cell.y : 0.0);
    for (int column = 7; column > 0; column--) {
        for (int row = 0; row < 8; row++) {
            vec2 at = topLeft + (vec2(float(column), float(row)) + 0.5) / atlas;
            if (textureLod(Sampler0, at, 0.0).a > 0.0) return float(column + 1);
        }
    }
    return 1.0;
}

// Which corner of its glyph this vertex is, in the game's order: top-left,
// bottom-left, bottom-right, top-right. Read off the UV, never the vertex
// index: the game insets a glyph's UVs a hundredth of a texel inside its rect
// (FontTexture), so a left or top corner sits just past a whole texel and a
// right or bottom one just short of the next. The index is not ours to read:
// the GUI shares one vertex buffer between every draw and gives each a base
// vertex of its byte offset over its vertex size, which is a multiple of four
// only by luck, so the letters came out blank whenever the screen happened to
// put the text at an odd offset (a chat line, but not with "/" typed).
int rtx_corner() {
    vec2 inset = fract(UV0 * vec2(textureSize(Sampler0, 0)));
    bool right = inset.x > 0.5;
    bool bottom = inset.y > 0.5;
    return right ? (bottom ? 2 : 3) : (bottom ? 1 : 0);
}

// Runs after vanilla's main, so everything vanilla set is already set; only a
// letter in a text effect's colour is changed.
void rtx_vertex() {
    rtxA0 = vec4(0.0);
    rtxA2 = vec4(0.0);
    rtxW = vec4(0.0, 0.0, Position.xy);
    rtxFlat = vec3(0.0, 8.0, Color.a);
    rtxGlyph = vec4(-1.0);
    rtxGlyphDensity = 1.0;
    // GUI text only, which is drawn with an orthographic projection.
    if (ProjMat[3][3] != 1.0) return;
    ivec3 rgb = ivec3(round(Color.rgb * 255.0));
    // A quarter of an effect's colour is its shadow, which the effect redraws
    // itself: this copy is moved off the screen.
    if (rgb.r == 63 && rgb.b == 62 && rtx_known(rgb.g)) {
        gl_Position = vec4(-4.0, -4.0, 0.0, 1.0);
        return;
    }
    if (rgb.r != 252 || rgb.b != 248 || (rgb.g & 3) != 0 || !rtx_known(rgb.g >> 2)) return;
    int id = rgb.g >> 2;
    int corner = rtx_corner();
    rtxGlyph = rtx_glyph_bounds(corner);
    vec4 room = rtx_pad(id) * RTX_PAD_SCALE;
    vec3 grown = Position;
    grown.x += corner < 2 ? -room.x : room.z;
    grown.y += (corner == 0 || corner == 3) ? -room.y : room.w;
    gl_Position = ProjMat * ModelViewMat * vec4(grown, 1.0);
    rtxW = vec4(corner == 0 ? 1.0 : 0.0, corner == 2 ? 1.0 : 0.0, grown.xy);
    if (corner == 0) rtxA0 = vec4(Position.xy, UV0);
    if (corner == 2) rtxA2 = vec4(Position.xy, UV0);
    rtxFlat = vec3(float(id), rtxGlyph.z > 0.0 ? rtxGlyph.z / rtxGlyphDensity : rtx_ink_width(corner), Color.a);
}
void main() {
    rpe_vertex_main();

    // Perspective text (signs/nameplates) must never become a HUD.
    if (abs(ProjMat[3][3] - 1.0) < 0.001) {
      ivec3 mark = ivec3(floor(Color.rgb * 255.0 + 0.5));
      vec2 gui = vec2(2.0 / ProjMat[0][0], -2.0 / ProjMat[1][1]);
      
    }
    rtx_vertex();
}
// rpai-merge:end vertex-epilogue
