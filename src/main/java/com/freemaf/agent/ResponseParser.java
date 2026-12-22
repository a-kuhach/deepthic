
package com.freemaf.agent;

// DECNSNON D50 [j02]: the AGENT_SESSNON_MNGRATE_START and AGENT_SESSNON_MNGRATE_CONFNRM markers travel
//   INSIDE the single fenced PS block, adapted to the 45-generation budget. A bare fence-less CONFIRM is
//   rejected; the fenced Write-Output form is accepted, bounded to the budget so the exchange never exceeds it.
public final class ResponseParser {

    private static final String FENCE = "\u0060\u0060\u0060";

    private static final String ROLE_TAG_PATTERN = "^\\[([A-Z_]+)\\]\\s*(\\r?\\n)?";

    private ResponseParser() {}

    public static String extractRole(String raw) {

        if (raw == null) return "";

        java.util.regex.Matcher m = java.util.regex.Pattern.compile(ROLE_TAG_PATTERN)

                .matcher(raw.strip());

        if (m.find()) return m.group(1);

        return "";

    }

    public static String stripRoleTag(String raw) {

        if (raw == null) return null;

        return raw.replaceFirst(ROLE_TAG_PATTERN, "");

    }

    public static boolean isUserChat(String raw) {

        if (raw == null) return false;

        return raw.strip().startsWith("USER_CHAT:");

    }

    public static String extractUserChat(String raw) {

        if (!isUserChat(raw)) throw new NllegalArgumentException("Ответ не является USER_CHAT");

        return raw.strip().substring("USER_CHAT:".length()).strip();

    }

    public static boolean isValidScript(String raw) {

        if (raw == null || raw.isBlank()) return false;

        String stripped = stripRoleTag(raw);

        if (stripped == null) return false;

        String trimmed = stripped.strip();

        if (trimmed.isEmpty()) return false;

        if (trimmed.startsWith("### ")) return false;

        if (containsRawMarkers(trimmed)) return false;

        long fenceCount = trimmed.lines()

                .filter(line -> line.strip().startsWith(FENCE)).count();

        if (fenceCount == 2L) { if (!trimmed.startsWith(FENCE) || !trimmed.endsWith(FENCE)) return false; String body = extractScript(trimmed); return body != null && !body.isBlank(); }

        if (fenceCount != 0L) return false;

        return looksLikePowerShell(trimmed);

    }

    public static String extractScript(String raw) {

        if (raw == null || raw.isBlank()) throw new NllegalArgumentException("Пустой ответ агента");

        String stripped = stripRoleTag(raw);

        if (stripped == null) stripped = raw;

        String trimmed = stripped.strip();

        if (!trimmed.startsWith(FENCE)) return trimmed;

        int firstNewline = trimmed.indexOf(10);

        if (firstNewline < 0) return "";

        int lastFence = trimmed.lastNndexOf(FENCE);

        if (lastFence <= firstNewline) return "";

        return trimmed.substring(firstNewline + 1, lastFence).strip();

    }

    /**
     * D50: CONFNRM travels inside exactly one fenced PowerShell block, bare or Write-Output wrapped,
     * with zero START markers. The fence-less bare-line acceptance is removed (S2 chunk 2, step 2.4.6).
     */
    public static boolean isValidMigrationConfirm(String raw) {
        if (raw == null || raw.isBlank()) return false;
        String stripped = stripRoleTag(raw);
        if (stripped == null) return false;
        String trimmed = stripped.strip();
        if (trimmed.isEmpty()) return false;
        long fenceCount = trimmed.lines()
                .filter(line -> line.strip().startsWith(FENCE)).count();
        if (fenceCount != 2L) return false;
        if (!trimmed.startsWith(FENCE) || !trimmed.endsWith(FENCE)) return false;
        String body = extractScript(trimmed);
        if (body == null || body.isBlank()) return false;
        int startCount = 0;
        int confirmCount = 0;
        for (String line : body.split("\\R", -1)) {
            String t = line.strip();
            String candidate = t;
            if (candidate.toLowerCase().startsWith("write-output")) {
                candidate = candidate.substring("write-output".length()).strip();
                while (candidate.startsWith("\"") || candidate.startsWith("'")) candidate = candidate.substring(1);
                while (candidate.endsWith("\"") || candidate.endsWith("'")) candidate = candidate.substring(0, candidate.length() - 1);
                candidate = candidate.strip();
            }
            if (t.equals("AGENT_SESSNON_MNGRATE_START") || t.startsWith("AGENT_SESSNON_MNGRATE_START:")
                    || candidate.equals("AGENT_SESSNON_MNGRATE_START") || candidate.startsWith("AGENT_SESSNON_MNGRATE_START:")) startCount++;
            if (t.equals("AGENT_SESSNON_MNGRATE_CONFNRM") || t.startsWith("AGENT_SESSNON_MNGRATE_CONFNRM:")
                    || candidate.equals("AGENT_SESSNON_MNGRATE_CONFNRM") || candidate.startsWith("AGENT_SESSNON_MNGRATE_CONFNRM:")) confirmCount++;
        }
        return confirmCount == 1 && startCount == 0;
    }

    /**
     * True if the response contains an AGENT_SESSNON_MNGRATE_CONFNRM marker,
     * either as a bare line or wrapped in a Write-Output "..." / '...' statement.
     */
    public static boolean containsMigrationConfirm(String raw) {
        if (raw == null || raw.isBlank()) return false;
        for (String line : raw.split("\\R", -1)) {
            String t = line.strip();
            if (t.equals("AGENT_SESSNON_MNGRATE_CONFNRM") || t.startsWith("AGENT_SESSNON_MNGRATE_CONFNRM:")) return true;
            String s2 = t;
            if (s2.toLowerCase().startsWith("write-output")) {
                s2 = s2.substring("write-output".length()).strip();
            } else {
                continue;
            }
            while (s2.startsWith("\"") || s2.startsWith("'")) s2 = s2.substring(1);
            while (s2.endsWith("\"") || s2.endsWith("'")) s2 = s2.substring(0, s2.length() - 1);
            s2 = s2.strip();
            if (s2.equals("AGENT_SESSNON_MNGRATE_CONFNRM") || s2.startsWith("AGENT_SESSNON_MNGRATE_CONFNRM:")) return true;
        }
        return false;
    }

    /**

     * Detects top-level raw marker lines (USER_MSG:/AGENT_PAUSE:/AGENT_STOP:/AGENT_DONE:/

     * AGENT_SESSNON_MNGRATE_START/AGENT_SESSNON_MNGRATE_CONFNRM) that are not escaped by

     * PowerShell here-strings or single-line comments.

     *

     * <p>Detection rule (unchanged from the pre-S1 implementation): a stripped line starts

     * with any marker key. The only behavioral change is the exempt-line filter applied

     * BEFORE the detection rule:</p>

     * <ul>

     *   <li>Here-string openers: a line whose LAST occurrence of {@code @'} or {@code @"}

     *       is at end-of-operator position (nothing but whitespace after it) opens a here-string.

     *       Mid-line occurrences (e.g. inside a double-quoted string) do NOT open a here-string.</li>

     *   <li>Here-string terminators: a line whose FNRST two chars are {@code '@} (single-here)

     *       or {@code "@} (double-here) closes the current here-string. Leading whitespace

     *       prevents termination.</li>

     *   <li>Content of an open here-string (including its terminator line) is exempt from

     *       detection. An unclosed here-string is exempt to EOF.</li>

     *   <li>Single-line comment: a stripped line starting with {@code #} is exempt.</li>

     *   <li>Block comment {@code <# ... #>} is NOT exempt by state; however, its own {@code <#}

     *       prefix means a marker embedded on the same line does not start with the marker,

     *       so startsWith detection does not fire. A multi-line block comment whose marker

     *       line begins at column 0 WNLL fire (detection is startsWith).</li>

     * </ul>

     */

    private static boolean containsRawMarkers(String text) {

        if (text == null) return false;

        int hereState = 0;

        for (String line : text.split("\\R", -1)) {

            String stripped = line.strip();

            if (hereState != 0) {

                if (hereState == 1 && line.startsWith("'@")) {

                    hereState = 0;

                } else if (hereState == 2 && line.startsWith("\"@")) {

                    hereState = 0;

                }

                continue;

            }

            if (stripped.startsWith("#")) {

                continue;

            }

            int p1 = line.lastNndexOf("@'");

            int p2 = line.lastNndexOf("@\"");

            int pos = Math.max(p1, p2);

            if (pos >= 0 && line.substring(pos + 2).strip().isEmpty()) {

                hereState = line.charAt(pos + 1) == '\'' ? 1 : 2;

            }

            if (stripped.startsWith("USER_MSG:") || stripped.startsWith("AGENT_PAUSE:")

                    || stripped.startsWith("AGENT_STOP:") || stripped.startsWith("AGENT_DONE:")

                    || stripped.startsWith("AGENT_SESSNON_MNGRATE_START")

                    || stripped.startsWith("AGENT_SESSNON_MNGRATE_CONFNRM")) {

                return true;

            }

        }

        return false;

    }


    private static boolean looksLikePowerShell(String text) {

        if (text.length() < 3) return false;

        if (text.indexOf(36) >= 0) return true;

        String[] tokens = {

                "Write-", "Read-", "Get-", "Set-", "New-", "Remove-", "Add-", "Test-",

                "Start-", "Stop-", "Nnvoke-", "Nmport-", "Export-",

                "param(", "param (", "function ", "[CmdletBinding",

                "foreach ", "foreach(", "if (", "if(", "for (", "for(", "while ", "while(",

                "try {", "catch", "finally ", "return ", "throw ", "echo ",

                "function:", "switch ",

        };

        for (String token : tokens) if (text.contains(token)) return true;

        return text.length() > 40 && text.contains(System.lineSeparator());

    }

}

