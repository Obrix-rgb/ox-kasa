package dev.obrix.oxkasa;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Küçük, bağımlılıksız JSON okuyucu/yazıcı. */
public final class Json {
    private Json() {}

    public static Map<String, Object> nesne(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    public static String al(Map<String, Object> m, String k, String varsayilan) {
        Object o = m == null ? null : m.get(k);
        return o == null ? varsayilan : String.valueOf(o);
    }

    public static long alSayi(Map<String, Object> m, String k, long varsayilan) {
        Object o = m == null ? null : m.get(k);
        if (o instanceof Number) return ((Number) o).longValue();
        if (o instanceof String) {
            try {
                return Long.parseLong(((String) o).trim());
            } catch (Exception e) {
                return varsayilan;
            }
        }
        return varsayilan;
    }

    public static boolean alBool(Map<String, Object> m, String k, boolean varsayilan) {
        Object o = m == null ? null : m.get(k);
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof String) return "true".equalsIgnoreCase((String) o) || "1".equals(o);
        if (o instanceof Number) return ((Number) o).longValue() != 0;
        return varsayilan;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> alNesne(Map<String, Object> m, String k) {
        Object o = m == null ? null : m.get(k);
        return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    public static List<Object> alDizi(Map<String, Object> m, String k) {
        Object o = m == null ? null : m.get(k);
        return o instanceof List ? (List<Object>) o : new ArrayList<>();
    }

    // ---------------- yazma ----------------
    public static String yaz(Object o) {
        StringBuilder sb = new StringBuilder();
        yaz(o, sb);
        return sb.toString();
    }

    @SuppressWarnings("rawtypes")
    private static void yaz(Object o, StringBuilder sb) {
        if (o == null) {
            sb.append("null");
        } else if (o instanceof String) {
            tirnakla((String) o, sb);
        } else if (o instanceof Boolean) {
            sb.append(o.toString());
        } else if (o instanceof Double || o instanceof Float) {
            double d = ((Number) o).doubleValue();
            if (d == Math.rint(d) && !Double.isInfinite(d)) sb.append((long) d);
            else sb.append(d);
        } else if (o instanceof Number) {
            sb.append(o.toString());
        } else if (o instanceof Map) {
            sb.append('{');
            boolean ilk = true;
            for (Object e0 : ((Map) o).entrySet()) {
                Map.Entry e = (Map.Entry) e0;
                if (!ilk) sb.append(',');
                ilk = false;
                tirnakla(String.valueOf(e.getKey()), sb);
                sb.append(':');
                yaz(e.getValue(), sb);
            }
            sb.append('}');
        } else if (o instanceof Iterable) {
            sb.append('[');
            boolean ilk = true;
            for (Object v : (Iterable) o) {
                if (!ilk) sb.append(',');
                ilk = false;
                yaz(v, sb);
            }
            sb.append(']');
        } else if (o instanceof Object[]) {
            sb.append('[');
            Object[] a = (Object[]) o;
            for (int i = 0; i < a.length; i++) {
                if (i > 0) sb.append(',');
                yaz(a[i], sb);
            }
            sb.append(']');
        } else if (o instanceof Boolean) {
            sb.append(o.toString());
        } else if (o instanceof long[]) {
            long[] a = (long[]) o;
            sb.append('[');
            for (int i = 0; i < a.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(a[i]);
            }
            sb.append(']');
        } else {
            tirnakla(o.toString(), sb);
        }
    }

    private static void tirnakla(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                default:
                    if (c < 0x20 || c == 0x2028 || c == 0x2029) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    // ---------------- okuma ----------------
    public static Object ayristir(String s) {
        Okuyucu o = new Okuyucu(s == null ? "" : s);
        o.bosluk();
        return o.deger();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> nesneOku(String s) {
        Object o;
        try {
            o = ayristir(s);
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
        return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>();
    }

    private static final class Okuyucu {
        private final String s;
        private int i;

        Okuyucu(String s) {
            this.s = s;
        }

        void bosluk() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        char bak() {
            if (i >= s.length()) throw new IllegalArgumentException("json bitti");
            return s.charAt(i);
        }

        Object deger() {
            bosluk();
            char c = bak();
            switch (c) {
                case '{': return nesne();
                case '[': return dizi();
                case '"': return metin();
                case 't':
                    bekle("true");
                    return Boolean.TRUE;
                case 'f':
                    bekle("false");
                    return Boolean.FALSE;
                case 'n':
                    bekle("null");
                    return null;
                default: return sayi();
            }
        }

        private void bekle(String w) {
            if (!s.startsWith(w, i)) throw new IllegalArgumentException("beklenen " + w);
            i += w.length();
        }

        Map<String, Object> nesne() {
            Map<String, Object> m = new LinkedHashMap<>();
            i++;
            bosluk();
            if (bak() == '}') {
                i++;
                return m;
            }
            while (true) {
                bosluk();
                String k = metin();
                bosluk();
                if (bak() != ':') throw new IllegalArgumentException("':' bekleniyor");
                i++;
                m.put(k, deger());
                bosluk();
                char c = bak();
                if (c == ',') {
                    i++;
                    continue;
                }
                if (c == '}') {
                    i++;
                    return m;
                }
                throw new IllegalArgumentException("nesne kapanmadı");
            }
        }

        List<Object> dizi() {
            List<Object> l = new ArrayList<>();
            i++;
            bosluk();
            if (bak() == ']') {
                i++;
                return l;
            }
            while (true) {
                l.add(deger());
                bosluk();
                char c = bak();
                if (c == ',') {
                    i++;
                    continue;
                }
                if (c == ']') {
                    i++;
                    return l;
                }
                throw new IllegalArgumentException("dizi kapanmadı");
            }
        }

        String metin() {
            if (bak() != '"') throw new IllegalArgumentException("metin bekleniyor");
            i++;
            StringBuilder sb = new StringBuilder();
            while (true) {
                char c = s.charAt(i++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    char e = s.charAt(i++);
                    switch (e) {
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'u':
                            sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                            break;
                        default: sb.append(e);
                    }
                } else {
                    sb.append(c);
                }
            }
        }

        Object sayi() {
            int bas = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            String t = s.substring(bas, i);
            if (t.isEmpty()) throw new IllegalArgumentException("sayı bekleniyor");
            if (t.indexOf('.') < 0 && t.indexOf('e') < 0 && t.indexOf('E') < 0) {
                return Long.parseLong(t);
            }
            return Double.parseDouble(t);
        }
    }
}
