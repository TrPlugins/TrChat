package me.arasple.mc.trchat.module.internal.filter;

import java.text.Normalizer;
import java.util.*;

/**
 * @author andy
 * @version 2.2
 * -
 * <a href="https://github.com/andyzty/sensitivewd-filter">...</a>
 */
public class Filter {

    private static FilterSet SET;
    private static Map<Integer, WordNode> NODES;
    private static Set<Integer> PUNCTUATIONS_SET;
    private static char SIGN;
    private static List<String> WHITE_WORDS = Collections.emptyList();
    private static boolean NORMALIZE_FANCY_TEXT = false;
    private static final int SKIP = -1;

    /**
     * 白名单短语。命中的字符区间不会被敏感词过滤替换。
     */
    public static void setWhiteWords(List<String> words) {
        List<String> converted = new ArrayList<>();
        if (words != null) {
            for (String word : words) {
                if (word == null || word.isEmpty()) {
                    continue;
                }
                converted.add(word);
            }
        }
        WHITE_WORDS = converted;
    }

    /**
     * 是否把花体 Unicode 等兼容字符归一化后再参与敏感词匹配。
     * 只影响匹配，发送给玩家的文本保持原样。
     */
    public static void setNormalizeFancyText(boolean enabled) {
        NORMALIZE_FANCY_TEXT = enabled;
    }

    public static void setPunctuations(List<String> punctuations) {
        PUNCTUATIONS_SET = new HashSet<>();
        addPunctuations(punctuations);
    }

    public static void setSensitiveWord(List<String> punctuations) {
        SET = new FilterSet();
        NODES = new HashMap<>();
        addSensitiveWord(punctuations);
    }

    public static void setReplacement(char sign) {
        Filter.SIGN = sign;
    }

    private static void addPunctuations(List<String> punctuations) {
        if (!punctuations.isEmpty()) {
            char[] chs;
            for (String curr : punctuations) {
                chs = curr.toCharArray();
                for (char c : chs) {
                    PUNCTUATIONS_SET.add(charConvert(c));
                }
            }
        }
    }

    public static void addSensitiveWord(List<String> words) {
        if (!words.isEmpty()) {
            char[] chs;
            int fchar;
            int lastIndex;
            WordNode fnode;
            for (String curr : words) {
                chs = normalizeWord(curr).toCharArray();
                if (chs.length == 0) {
                    continue;
                }
                fchar = charConvert(chs[0]);
                if (SET.contains(fchar)) {
                    SET.add(fchar);
                    fnode = new WordNode(fchar, chs.length == 1);
                    NODES.put(fchar, fnode);
                } else {
                    fnode = NODES.get(fchar);
                    if (!fnode.isLast() && chs.length == 1) {
                        fnode.setLast(true);
                    }
                }
                lastIndex = chs.length - 1;
                for (int i = 1; i < chs.length; i++) {
                    fnode = fnode.addIfNoExist(charConvert(chs[i]), i == lastIndex);
                }
            }
        }
    }

    public static FilteredObject doFilter(String src) {
        char[] chs = src.toCharArray();
        int[] chars = matchingChars(src);
        int length = chs.length, curr, k, count = 0;
        boolean[] protectedChars = buildProtected(chars);
        int[] matched = new int[length];
        int generation = 0;
        WordNode node;
        for (int i = 0; i < length; i++) {
            if (protectedChars[i] || chars[i] == SKIP) {
                continue;
            }
            curr = charConvert((char) chars[i]);
            if (SET.contains(curr)) {
                continue;
            }
            node = NODES.get(curr);
            if (node == null) {
                continue;
            }
            generation++;
            matched[i] = generation;
            if (i + 1 < length && chars[i + 1] == SKIP) {
                // 补充字符占据两个 UTF-16 单元，替换时一并覆盖
                matched[i + 1] = generation;
            }
            boolean couldMark = false;
            int markNum = -1;
            if (node.isLast()) {
                couldMark = true;
                markNum = 0;
            }
            k = i;
            while (++k < length) {
                if (protectedChars[k]) {
                    break;
                }
                if (chars[k] == SKIP) {
                    continue;
                }
                int temp = charConvert((char) chars[k]);
                WordNode next = node.querySub(temp);
                if (next == null) {
                    // 只有当前节点不接受该字符时才按忽略符号跳过，
                    // 否则词库中的符号（如 @$$）永远无法命中。
                    if (PUNCTUATIONS_SET != null && PUNCTUATIONS_SET.contains(temp)) {
                        continue;
                    }
                    break;
                }
                node = next;
                matched[k] = generation;
                if (k + 1 < length && chars[k + 1] == SKIP) {
                    matched[k + 1] = generation;
                }
                if (node.isLast()) {
                    couldMark = true;
                    markNum = k - i;
                }
            }
            if (couldMark) {
                // 按 generation 标记全部命中单元；补充字符的第二个单元也在其中。
                for (k = i; k < length; k++) {
                    if (matched[k] == generation && !protectedChars[k]) {
                        // 补充字符只保留一个替换符，避免长度翻倍
                        chs[k] = chars[k] == SKIP ? '\0' : SIGN;
                    }
                }
                count++;
                i = i + markNum;
            }
        }
        StringBuilder filtered = new StringBuilder(length);
        for (char c : chs) {
            if (c != '\0') {
                filtered.append(c);
            }
        }
        return new FilteredObject(filtered.toString(), count);
    }

    /**
     * 标记白名单短语覆盖的字符区间。短语中的字符允许被忽略符号隔开。
     */
    private static boolean[] buildProtected(int[] chars) {
        boolean[] protectedChars = new boolean[chars.length];
        for (String raw : WHITE_WORDS) {
            char[] wordChars = normalizeWord(raw).toCharArray();
            if (wordChars.length == 0) {
                continue;
            }
            int[] word = new int[wordChars.length];
            for (int i = 0; i < wordChars.length; i++) {
                word[i] = charConvert(wordChars[i]);
            }
            int w = 0;
            int start = 0;
            for (int i = 0; i < chars.length; i++) {
                if (chars[i] == SKIP) {
                    continue;
                }
                int c = charConvert((char) chars[i]);
                if (w == 0 && c != word[0]) {
                    continue;
                }
                if (c == word[w]) {
                    if (w == 0) {
                        start = i;
                    }
                    w++;
                    if (w == word.length) {
                        for (int j = start; j <= i; j++) {
                            protectedChars[j] = true;
                        }
                        w = 0;
                    }
                } else if (PUNCTUATIONS_SET == null || !PUNCTUATIONS_SET.contains(c)) {
                    w = c == word[0] ? 1 : 0;
                    if (w == 1) {
                        start = i;
                    }
                }
            }
        }
        return protectedChars;
    }

    /**
     * 把词库字符串折叠为用于匹配的字符序列。关闭归一化时保持原样。
     */
    private static String normalizeWord(String word) {
        if (!NORMALIZE_FANCY_TEXT) {
            return word;
        }
        StringBuilder normalized = new StringBuilder(word.length());
        word.codePoints().forEach(codePoint -> normalized.append((char) normalizeCodePoint(codePoint)));
        return normalized.toString();
    }

    /**
     * 生成与原字符串 UTF-16 下标一一对应的匹配字符序列。
     * 补充字符的第二个单元标记为 SKIP，避免被当成独立字符参与匹配。
     */
    private static int[] matchingChars(String source) {
        int[] chars = new int[source.length()];
        if (!NORMALIZE_FANCY_TEXT) {
            for (int i = 0; i < chars.length; i++) {
                chars[i] = source.charAt(i);
            }
            return chars;
        }
        for (int offset = 0; offset < source.length(); ) {
            int codePoint = source.codePointAt(offset);
            chars[offset] = normalizeCodePoint(codePoint);
            if (Character.charCount(codePoint) == 2) {
                chars[offset + 1] = SKIP;
            }
            offset += Character.charCount(codePoint);
        }
        return chars;
    }

    private static int normalizeCodePoint(int codePoint) {
        String folded = Normalizer.normalize(new String(Character.toChars(codePoint)), Normalizer.Form.NFKC);
        return folded.isEmpty() ? (char) codePoint : (char) folded.codePointAt(0);
    }

    private static int charConvert(char src) {
        int r = BCConvert.qj2bj(src);
        return (r >= 'A' && r <= 'Z') ? r + 32 : r;
    }

}
