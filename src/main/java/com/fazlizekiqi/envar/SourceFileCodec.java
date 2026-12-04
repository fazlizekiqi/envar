package com.fazlizekiqi.envar;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.representer.Representer;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads and writes key/value pairs from .env, .properties and YAML files.
 * .env and .properties edits are applied in place, so comments and untouched lines are preserved.
 * YAML is rewritten from the flattened (dotted) keys, so comments are lost.
 */
public final class SourceFileCodec {

    public enum Format {ENV, PROPERTIES, YAML}

    private static final Pattern ENV_LINE = Pattern.compile("^(\\s*)(export\\s+)?([^\\s=#]+)(\\s*=\\s*)(.*)$");
    private static final Pattern ENV_KEY = Pattern.compile("[^\\s=#]+");
    private static final Pattern INTEGER = Pattern.compile("-?\\d{1,18}");
    private static final Pattern DECIMAL = Pattern.compile("-?\\d+\\.\\d+");

    private SourceFileCodec() {
    }

    public static Format formatOf(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        if (name.endsWith(".yaml") || name.endsWith(".yml")) return Format.YAML;
        if (name.endsWith(".properties")) return Format.PROPERTIES;
        if (name.endsWith(".env") || name.startsWith(".env.")) return Format.ENV;
        return null;
    }

    public static boolean isSupported(String fileName) {
        return formatOf(fileName) != null;
    }

    public static Map<String, String> read(Path path) throws IOException {
        Format format = requireFormat(path);
        if (!Files.exists(path)) return new LinkedHashMap<>();
        return switch (format) {
            case ENV -> readEnv(Files.readAllLines(path, StandardCharsets.UTF_8));
            case PROPERTIES -> readProperties(Files.readAllLines(path, StandardCharsets.UTF_8));
            case YAML -> toStrings(readYamlTyped(path));
        };
    }

    public static void write(Path path, Map<String, String> values) throws IOException {
        Format format = requireFormat(path);
        if (format == Format.ENV) {
            for (String key : values.keySet()) {
                if (!ENV_KEY.matcher(key).matches()) {
                    throw new IOException("Invalid key \"" + key + "\": keys in .env files cannot contain spaces, '=' or '#'");
                }
            }
        }
        switch (format) {
            case ENV -> Files.write(path, writeEnv(existingLines(path), values), StandardCharsets.UTF_8);
            case PROPERTIES -> Files.write(path, writeProperties(existingLines(path), values), StandardCharsets.UTF_8);
            case YAML -> writeYaml(path, values);
        }
    }

    private static Format requireFormat(Path path) throws IOException {
        Format format = formatOf(path.getFileName().toString());
        if (format == null) throw new IOException("Unsupported file type: " + path.getFileName());
        return format;
    }

    private static List<String> existingLines(Path path) throws IOException {
        return Files.exists(path) ? Files.readAllLines(path, StandardCharsets.UTF_8) : new ArrayList<>();
    }

    // ---------- .env ----------

    private static Map<String, String> readEnv(List<String> lines) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String line : lines) {
            Matcher m = ENV_LINE.matcher(line);
            if (isCommentOrBlank(line) || !m.matches()) continue;
            result.put(m.group(3), parseEnvValue(m.group(5)));
        }
        return result;
    }

    private static List<String> writeEnv(List<String> lines, Map<String, String> values) {
        Map<String, String> remaining = new LinkedHashMap<>(values);
        Set<String> seen = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (String line : lines) {
            Matcher m = ENV_LINE.matcher(line);
            if (isCommentOrBlank(line) || !m.matches()) {
                out.add(line);
                continue;
            }
            String key = m.group(3);
            if (!values.containsKey(key) || !seen.add(key)) continue; // deleted or duplicate
            String newValue = values.get(key);
            remaining.remove(key);
            if (newValue.equals(parseEnvValue(m.group(5)))) {
                out.add(line);
            } else {
                out.add(m.group(1) + (m.group(2) == null ? "" : m.group(2)) + key + "=" + formatEnvValue(newValue));
            }
        }
        remaining.forEach((key, value) -> out.add(key + "=" + formatEnvValue(value)));
        return out;
    }

    private static boolean isCommentOrBlank(String line) {
        String trimmed = line.trim();
        return trimmed.isEmpty() || trimmed.startsWith("#");
    }

    static String parseEnvValue(String raw) {
        if (raw.isEmpty()) return "";
        char first = raw.charAt(0);
        if (first == '"' || first == '\'') {
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (c == first) return sb.toString();
                if (first == '"' && c == '\\' && i + 1 < raw.length()) {
                    char n = raw.charAt(++i);
                    sb.append(switch (n) {
                        case 'n' -> '\n';
                        case 'r' -> '\r';
                        case 't' -> '\t';
                        default -> n;
                    });
                } else {
                    sb.append(c);
                }
            }
        }
        Matcher comment = Pattern.compile("\\s#").matcher(raw);
        return (comment.find() ? raw.substring(0, comment.start()) : raw).trim();
    }

    private static String formatEnvValue(String value) {
        boolean needsQuotes = !value.equals(value.trim()) || value.chars().anyMatch(c ->
                Character.isWhitespace(c) || c == '#' || c == '"' || c == '\'' || c == '\\');
        if (!needsQuotes) return value;
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\"";
    }

    // ---------- .properties ----------

    private record Segment(List<String> rawLines, String key, String value) {
    }

    private static List<Segment> propertySegments(List<String> lines) {
        List<Segment> segments = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String trimmed = line.stripLeading();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) {
                segments.add(new Segment(List.of(line), null, null));
                continue;
            }
            List<String> group = new ArrayList<>(List.of(line));
            while (endsWithContinuation(group.get(group.size() - 1)) && i + 1 < lines.size()) {
                group.add(lines.get(++i));
            }
            Properties props = new Properties();
            try {
                props.load(new StringReader(String.join("\n", group)));
            } catch (IOException | IllegalArgumentException e) {
                segments.add(new Segment(group, null, null));
                continue;
            }
            Iterator<String> names = props.stringPropertyNames().iterator();
            if (names.hasNext()) {
                String key = names.next();
                segments.add(new Segment(group, key, props.getProperty(key)));
            } else {
                segments.add(new Segment(group, null, null));
            }
        }
        return segments;
    }

    private static boolean endsWithContinuation(String line) {
        int count = 0;
        for (int i = line.length() - 1; i >= 0 && line.charAt(i) == '\\'; i--) count++;
        return count % 2 == 1;
    }

    private static Map<String, String> readProperties(List<String> lines) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Segment s : propertySegments(lines)) {
            if (s.key() != null) result.put(s.key(), s.value());
        }
        return result;
    }

    private static List<String> writeProperties(List<String> lines, Map<String, String> values) {
        Map<String, String> remaining = new LinkedHashMap<>(values);
        Set<String> seen = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (Segment s : propertySegments(lines)) {
            if (s.key() == null) {
                out.addAll(s.rawLines());
                continue;
            }
            if (!values.containsKey(s.key()) || !seen.add(s.key())) continue;
            remaining.remove(s.key());
            if (values.get(s.key()).equals(s.value())) {
                out.addAll(s.rawLines());
            } else {
                out.add(escapeProperty(s.key(), true) + "=" + escapeProperty(values.get(s.key()), false));
            }
        }
        remaining.forEach((key, value) -> out.add(escapeProperty(key, true) + "=" + escapeProperty(value, false)));
        return out;
    }

    private static String escapeProperty(String text, boolean isKey) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case ' ' -> sb.append(isKey || i == 0 ? "\\ " : " ");
                case '=', ':', '#', '!' -> sb.append(isKey ? "\\" + c : String.valueOf(c));
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    // ---------- YAML ----------

    private static Yaml newYaml(boolean dump) {
        LoaderOptions loaderOptions = new LoaderOptions();
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setIndent(2);
        options.setIndicatorIndent(0);
        options.setAllowUnicode(true);
        return dump
                ? new Yaml(new SafeConstructor(loaderOptions), new Representer(options), options)
                : new Yaml(new SafeConstructor(loaderOptions));
    }

    private static Map<String, Object> readYamlTyped(Path path) throws IOException {
        List<Object> documents = new ArrayList<>();
        try {
            newYaml(false).loadAll(Files.readString(path, StandardCharsets.UTF_8)).forEach(documents::add);
        } catch (RuntimeException e) {
            throw new IOException("Invalid YAML: " + e.getMessage(), e);
        }
        Map<String, Object> flat = new LinkedHashMap<>();
        if (!documents.isEmpty()) flatten("", documents.get(0), flat);
        return flat;
    }

    @SuppressWarnings("unchecked")
    private static void flatten(String prefix, Object node, Map<String, Object> out) {
        if (node instanceof Map<?, ?> map) {
            if (map.isEmpty() && !prefix.isEmpty()) out.put(prefix, "");
            map.forEach((k, v) -> flatten(prefix.isEmpty() ? String.valueOf(k) : prefix + "." + k, v, out));
        } else if (node instanceof List<?> list) {
            if (list.isEmpty() && !prefix.isEmpty()) out.put(prefix, "");
            for (int i = 0; i < list.size(); i++) flatten(prefix + "[" + i + "]", list.get(i), out);
        } else if (!prefix.isEmpty()) {
            out.put(prefix, node);
        }
    }

    private static Map<String, String> toStrings(Map<String, Object> typed) {
        Map<String, String> result = new LinkedHashMap<>();
        typed.forEach((k, v) -> result.put(k, v == null ? "" : String.valueOf(v)));
        return result;
    }

    private static void writeYaml(Path path, Map<String, String> values) throws IOException {
        Map<String, Object> original = new LinkedHashMap<>();
        if (Files.exists(path)) {
            try {
                int count = 0;
                for (Object ignored : newYaml(false).loadAll(Files.readString(path, StandardCharsets.UTF_8))) count++;
                if (count > 1) throw new IOException("Multi-document YAML files are read-only");
            } catch (RuntimeException e) {
                throw new IOException("Invalid YAML: " + e.getMessage(), e);
            }
            original = readYamlTyped(path);
        }

        Object root = null;
        for (Map.Entry<String, String> entry : values.entrySet()) {
            List<Object> tokens = tokenize(entry.getKey());
            if (tokens.isEmpty()) continue;
            root = put(root, tokens, 0, coerce(entry.getKey(), entry.getValue(), original));
        }
        String dumped = root == null ? "" : newYaml(true).dump(root);
        Files.writeString(path, dumped, StandardCharsets.UTF_8);
    }

    private static Object coerce(String key, String value, Map<String, Object> original) {
        if (original.containsKey(key)) {
            Object old = original.get(key);
            if ((old == null ? "" : String.valueOf(old)).equals(value)) return old;
        }
        if (value.equals("true")) return Boolean.TRUE;
        if (value.equals("false")) return Boolean.FALSE;
        if (INTEGER.matcher(value).matches()) return Long.parseLong(value);
        if (DECIMAL.matcher(value).matches()) return Double.parseDouble(value);
        return value;
    }

    private static List<Object> tokenize(String key) {
        List<Object> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c == '.') {
                if (current.length() > 0) tokens.add(current.toString());
                current.setLength(0);
            } else if (c == '[') {
                int end = key.indexOf(']', i);
                String index = end > i ? key.substring(i + 1, end) : "";
                if (!index.matches("\\d+")) {
                    current.append(c);
                    continue;
                }
                if (current.length() > 0) tokens.add(current.toString());
                current.setLength(0);
                tokens.add(Integer.parseInt(index));
                i = end;
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) tokens.add(current.toString());
        return tokens;
    }

    @SuppressWarnings("unchecked")
    private static Object put(Object node, List<Object> tokens, int i, Object value) {
        Object token = tokens.get(i);
        boolean last = i == tokens.size() - 1;
        if (token instanceof Integer index) {
            List<Object> list = node instanceof List ? (List<Object>) node : new ArrayList<>();
            while (list.size() <= index) list.add(null);
            list.set(index, last ? value : put(list.get(index), tokens, i + 1, value));
            return list;
        }
        Map<String, Object> map = node instanceof Map ? (Map<String, Object>) node : new LinkedHashMap<>();
        map.put((String) token, last ? value : put(map.get(token), tokens, i + 1, value));
        return map;
    }
}
