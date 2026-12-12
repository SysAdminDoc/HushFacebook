/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.search;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Issue #683: a group's search result shows its member count only as text, in the app's language
 * and its short forms. Each of the languages Hushfacebook speaks reads its count, and a line with
 * no count, or a number that doesn't count members, reads none, so its row keeps its place.
 */
public class GroupMembersTest {
    private static final String DOT = " " + (char) 0xB7 + " ";
    private static final char NARROW_SPACE = (char) 0x202F;
    private static final char RIGHT_TO_LEFT = (char) 0x200F;

    /** One line per language as its group results write it, with the count it shows. */
    private static Map<String, Long> lines() {
        Map<String, Long> lines = new LinkedHashMap<>();
        lines.put("Public" + DOT + "12K members" + DOT + "10+ posts a day", 12_000L);
        lines.put("Private group" + DOT + "1.2M members", 1_200_000L);
        lines.put("Public" + DOT + "1,234 members", 1_234L);
        lines.put("Public" + DOT + "1 member", 1L);
        lines.put("عامة" + DOT + RIGHT_TO_LEFT + "12 ألف عضو" + DOT + "أكثر من 10 منشورات يوميًا", 12_000L);
        lines.put("عامة" + DOT + "١٫٢ ألف عضو", 1_200L);
        lines.put("Публична" + DOT + "1,2 хил. членове", 1_200L);
        lines.put("Öffentlich" + DOT + "1,2 Tsd. Mitglieder" + DOT + "10+ Beiträge pro Tag", 1_200L);
        lines.put("Privat" + DOT + "1.234 Mitglieder", 1_234L);
        lines.put("Público" + DOT + "3,4 M miembros", 3_400_000L);
        lines.put("Pública" + DOT + "1,2 mil miembros", 1_200L);
        lines.put("Public" + DOT + "12 k membres", 12_000L);
        lines.put("Public" + DOT + "12" + NARROW_SPACE + "345 membres", 12_345L);
        lines.put("Publik" + DOT + "1,2 rb anggota", 1_200L);
        lines.put("Privat" + DOT + "1,5 jt anggota", 1_500_000L);
        lines.put("Pubblico" + DOT + "12.345 membri", 12_345L);
        lines.put("Pubblico" + DOT + "1,2 Mln membri", 1_200_000L);
        lines.put("공개" + DOT + "멤버 1.2만명", 12_000L);
        lines.put("비공개" + DOT + "멤버 3,456명", 3_456L);
        lines.put("Público" + DOT + "1,2 mil membros", 1_200L);
        lines.put("Privado" + DOT + "2,5 mi membros", 2_500_000L);
        lines.put("Público" + DOT + "1 membro", 1L);
        lines.put("Открытая группа" + DOT + "1,2 тыс. участников", 1_200L);
        lines.put("Закрытая группа" + DOT + "3 млн участников", 3_000_000L);
        lines.put("สาธารณะ" + DOT + "สมาชิก 1.2 หมื่น คน", 12_000L);
        lines.put("สาธารณะ" + DOT + "สมาชิก 3.4K คน", 3_400L);
        lines.put("Herkese Açık" + DOT + "1,2 B üye", 1_200L);
        lines.put("Gizli" + DOT + "2,5 Mn üye", 2_500_000L);
        lines.put("Công khai" + DOT + "1,2K thành viên", 1_200L);
        lines.put("Riêng tư" + DOT + "3,4 triệu thành viên", 3_400_000L);
        lines.put("公开" + DOT + "1.2万位成员", 12_000L);
        lines.put("公開" + DOT + "1.2 萬位成員", 12_000L);
        return lines;
    }

    @Test
    public void eachLanguageReadsItsCount() {
        for (Map.Entry<String, Long> line : lines().entrySet()) {
            assertEquals(line.getKey(), (long) line.getValue(), GroupMembers.count(line.getKey()));
        }
    }

    /** Every language Hushfacebook speaks has a line above that reads, so none was left out. */
    @Test
    public void everyLanguageHasALine() {
        for (GroupMembers.Language language : GroupMembers.LANGUAGES) {
            boolean read = false;
            for (String line : lines().keySet()) {
                String lower = line.toLowerCase(java.util.Locale.ROOT);
                for (String word : language.words) {
                    if (lower.contains(word) && GroupMembers.count(line) > 0) read = true;
                }
            }
            assertEquals(language.tag + " has no line that reads", true, read);
            assertEquals(language.tag + "'s short forms and their sizes", language.shortForms.length, language.times.length);
        }
        assertEquals(16, GroupMembers.LANGUAGES.length);
    }

    @Test
    public void aLineWithNoCountReadsNone() {
        String[] none = {
                null,
                "",
                "Public" + DOT + "10+ posts a day",
                "Anna and 2 friends are members",
                "Public" + DOT + "members",
                "Öffentlich" + DOT + "Mitglieder seit 2019",
                "Public" + DOT + "12 posts" + DOT + "Join",
                new String(new char[GroupMembers.MAX_CHARS + 1]).replace((char) 0, 'a') + " 12 members",
        };
        for (String line : none) {
            assertEquals(String.valueOf(line), GroupMembers.NONE, GroupMembers.count(line));
        }
    }

    /**
     * The patch hands over every line under a group's name, one per line of the text: the count
     * comes from whichever line shows it, and one overlong line, like a long group description,
     * doesn't hide it.
     */
    @Test
    public void theCountComesFromWhicheverLineShowsIt() {
        String longLine = new String(new char[GroupMembers.MAX_CHARS + 1]).replace((char) 0, 'a');
        assertEquals(12_000L, GroupMembers.count("Public" + DOT + "12K members\nAnna and 2 friends are members"));
        assertEquals(3_400L, GroupMembers.count("Public" + DOT + "10+ posts a day\n3.4K members"));
        assertEquals(12_000L, GroupMembers.count(longLine + "\nPublic" + DOT + "12K members"));
        assertEquals(GroupMembers.NONE, GroupMembers.count("Public\n\n10+ posts a day\n"));
    }

    /** A decimal with no short form after it isn't a count of people. */
    @Test
    public void aDecimalWithoutAShortFormReadsNone() {
        assertEquals(GroupMembers.NONE, GroupMembers.count("Public" + DOT + "1.5 members"));
    }
}
