package me.arasple.mc.trchat.module.internal.filter;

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
    private static List<char[]> WHITE_WORDS = Collections.emptyList();

    /**
     * 白名单短语。命中的字符区间不会被敏感词过滤替换。
     */
    public static void setWhiteWords(List<String> words) {
        List<char[]> converted = new ArrayList<>();
        if (words != null) {
            for (String word : words) {
                if (word == null || word.isEmpty()) {
                    continue;
                }
                char[] chs = word.toCharArray();
                for (int i = 0; i < chs.length; i++) {
                    chs[i] = (char) charConvert(chs[i]);
                }
                converted.add(chs);
            }
        }
        WHITE_WORDS = converted;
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
                chs = curr.toCharArray();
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
        int length = chs.length, curr, k, count = 0;
        boolean[] protectedChars = buildProtected(chs);
        int[] matched = new int[length];
        int generation = 0;
        WordNode node;
        for (int i = 0; i < length; i++) {
            if (protectedChars[i]) {
                continue;
            }
            curr = charConvert(chs[i]);
            if (SET.contains(curr)) {
                continue;
            }
            node = NODES.get(curr);
            if (node == null) {
                continue;
            }
            generation++;
            matched[i] = generation;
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
                int temp = charConvert(chs[k]);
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
                if (node.isLast()) {
                    couldMark = true;
                    markNum = k - i;
                }
            }
            if (couldMark) {
                for (k = i; k <= i + markNum; k++) {
                    if (matched[k] == generation && !protectedChars[k]) {
                        chs[k] = SIGN;
                    }
                }
                count++;
                i = i + markNum;
            }
        }
        return new FilteredObject(new String(chs), count);
    }

    /**
     * 标记白名单短语覆盖的字符区间。短语中的字符允许被忽略符号隔开。
     */
    private static boolean[] buildProtected(char[] chs) {
        boolean[] protectedChars = new boolean[chs.length];
        for (char[] word : WHITE_WORDS) {
            int w = 0;
            int start = 0;
            for (int i = 0; i < chs.length; i++) {
                int c = charConvert(chs[i]);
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

    private static int charConvert(char src) {
        int r = BCConvert.qj2bj(src);
        return (r >= 'A' && r <= 'Z') ? r + 32 : r;
    }

}
