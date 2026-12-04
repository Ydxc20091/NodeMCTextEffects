import ai.resourcepack.engine.core.textfx.TextEffectPresets;
import ai.resourcepack.engine.core.textfx.TextEffectShaders;
import com.google.gson.GsonBuilder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;

final class CompileTextEffects {
    // These mappings shipped in MineJournal 1.1.0. Both encodings use the same IDs.
    private static final int JOURNAL_RED = 183;
    private static final int JOURNAL_BLUE = 163;
    private static final Map<String, String> STATIC_COLORS = Map.of(
            "tremor", "#9d2430", "seasick", "#428eaa", "spectrum", "#439284",
            "sunset", "#ca8050", "blaze", "#bd4f0c", "magma", "#a84417",
            "frostbite", "#68a5c1", "radioactive", "#4b8d20", "starlight", "#7b67ab");

    private record Row(String key, String name, String group, String description,
                       String sample, int id, String color, String fallback) {}

    public static void main(String[] args) throws Exception {
        Path output = Path.of(args[0]);
        var compiler = TextEffectShaders.get();
        var presets = TextEffectPresets.get().all();
        var priorIds = java.util.Arrays.stream(args[1].split(",")).toList();
        if (presets.size() != priorIds.size() || presets.size() != compiler.maxEffects()) {
            throw new IllegalStateException("Preset list and the published ID table must agree.");
        }
        var ids = new HashSet<String>();
        var effects = new ArrayList<TextEffectShaders.Effect>();
        var rows = new ArrayList<Row>();
        for (String key : priorIds) {
            if (!ids.add(key)) throw new IllegalStateException("Duplicate effect ID " + key);
            var preset = TextEffectPresets.get().find(key).orElseThrow();
            int index = rows.size();
            boolean tremor = key.equals("tremor");
            String glsl = tremor ? replace(preset.glsl(),
                    "vec3(1.0, 0.33, 0.33), vec3(1.0, 0.68, 0.5)",
                    "vec3(0.71, 0.065, 0.105), vec3(0.93, 0.23, 0.16)") : preset.glsl();
            var errors = compiler.problems(glsl);
            if (!errors.isEmpty()) throw new IllegalStateException(key + ": " + errors);
            effects.add(new TextEffectShaders.Effect(key, index, glsl, preset.pad()));
            rows.add(new Row(key, preset.name(), preset.group(), preset.blurb(), tremor ? "别下去" : preset.sample(),
                    index + 1, compiler.color(index), STATIC_COLORS.getOrDefault(key, "#c8cbd2")));
        }
        for (var group : compiler.groups()) {
            Path directory = output.resolve(Integer.toString(group.minFormat()));
            for (var file : compiler.files(group, effects).entrySet()) {
                Path destination = directory.resolve(file.getKey());
                Files.createDirectories(destination.getParent());
                String shader = file.getValue();
                if (file.getKey().endsWith(".vsh")) shader = vertex(shader);
                if (file.getKey().endsWith(".fsh")) shader = fragment(shader);
                Files.writeString(destination, shader, StandardCharsets.UTF_8);
            }
        }
        var gson = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
        Files.writeString(output.resolve("effects.json"), gson.toJson(rows) + "\n", StandardCharsets.UTF_8);
    }

    private static String vertex(String shader) {
        shader = replace(shader, "rgb.r != 252 || rgb.b != 248",
                "((rgb.r != 252 || rgb.b != 248) && (rgb.r != " + JOURNAL_RED + " || rgb.b != " + JOURNAL_BLUE + "))");
        return replace(shader, "            if (textureLod(Sampler0, at, 0.0).a > 0.0) return float(column + 1);",
                """
                            vec4 texel = textureLod(Sampler0, at, 0.0);
                #ifdef IS_GRAYSCALE
                            if (texel.r > 0.0) return float(column + 1);
                #else
                            if (texel.a > 0.0) return float(column + 1);
                #endif""");
    }

    private static String fragment(String shader) {
        if (!shader.contains("float rtxDensity = 1.0;")) {
            shader = replace(shader, "vec2 rtxRS;", "vec2 rtxRS;\nfloat rtxDensity = 1.0;");
            shader = replace(shader, "(rtxRA + floor(p) + 0.5)", "(rtxRA + floor(p * rtxDensity) + 0.5)");
        }
        String opening = shader.contains("    if (rtxGlyph.z > 0.0)")
                ? "        scale *= rtxDensity;\n    }"
                : "    float scale = max((a2.x - a0.x) / rtxRS.x, 1e-3);";
        boolean explicit = shader.contains("    if (rtxGlyph.z > 0.0)");
        String fallback = explicit ? " else if (rtxRS.y > 10.0) {" : "\n    if (rtxRS.y > 10.0) {";
        shader = replace(shader, opening, opening + fallback + """
                    // Native Unicode glyphs have two atlas texels per GUI pixel.
                    rtxDensity = 2.0;
                    rtxRS /= rtxDensity;
                    scale *= rtxDensity;
                }""");
        shader = replace(shader, "    f.w = rtxFlat.y;", "    f.w = rtxDensity > 1.0 ? rtxRS.x : rtxFlat.y;");
        return replace(shader, "    return texture(Sampler0, (rtxRA + floor(p * rtxDensity) + 0.5) / rtxAt).a;",
                """
                    vec4 texel = texture(Sampler0, (rtxRA + floor(p * rtxDensity) + 0.5) / rtxAt);
                #ifdef IS_GRAYSCALE
                    return texel.r;
                #else
                    return texel.a;
                #endif""");
    }

    private static String replace(String source, String from, String to) {
        int position = source.indexOf(from);
        if (position < 0 || source.indexOf(from, position + from.length()) >= 0) {
            throw new IllegalStateException("Shader template changed at " + from);
        }
        return source.substring(0, position) + to + source.substring(position + from.length());
    }
}
