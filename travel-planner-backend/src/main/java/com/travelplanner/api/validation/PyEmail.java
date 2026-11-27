package com.travelplanner.api.validation;

import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Port of what pydantic's {@code EmailStr} does (pydantic 2.10 with email-validator 2.1, no deliverability check):
 * the optional {@code Name <address>} form, trimming, the syntax rules and the normalised result. The reasons of the
 * errors are the texts of email-validator.
 *
 * <p>Known limits: domain names with non-ASCII characters are lower-cased and NFKC-normalised instead of the full
 * UTS 46 mapping; bracketed domain literals always fail with "not allowed here" (or a generic reason when they are
 * not an IPv4 address).
 */
final class PyEmail {

    /** The address is not valid; {@link #getMessage()} is the reason of email-validator. */
    static final class EmailFailure extends Exception {
        EmailFailure(String reason) {
            super(reason, null, false, false);
        }
    }

    private static final int MAX_INPUT_LENGTH = 2048;
    private static final int EMAIL_MAX_LENGTH = 254;
    private static final int LOCAL_PART_MAX_LENGTH = 64;
    private static final int DOMAIN_MAX_LENGTH = 255;
    private static final int DNS_LABEL_LENGTH_LIMIT = 63;
    private static final List<String> SPECIAL_USE = List.of("arpa", "invalid", "local", "localhost", "onion", "test");
    private static final List<String> CASE_INSENSITIVE_MAILBOXES = List.of("info", "marking", "sales", "support",
            "abuse", "noc", "security", "postmaster", "hostmaster", "usenet", "news", "webmaster", "www", "uucp", "ftp");

    private static final String ATEXT = "a-zA-Z0-9_!#$%&'*+\\-/=?^`{|}~";
    private static final Pattern DOT_ATOM_TEXT = Pattern.compile("[" + ATEXT + "]+(?:\\.[" + ATEXT + "]+)*");
    private static final String ATEXT_INTL = ATEXT + "\\u0080-\\x{10FFFF}";
    private static final Pattern DOT_ATOM_TEXT_INTL =
            Pattern.compile("[" + ATEXT_INTL + "]+(?:\\.[" + ATEXT_INTL + "]+)*");
    private static final Pattern ATEXT_INTL_CHAR = Pattern.compile("[." + ATEXT_INTL + "]");
    private static final Pattern HOSTNAME_CHAR = Pattern.compile("[a-zA-Z0-9\\-.\\u0080-\\x{10FFFF}]");
    private static final String LABEL = "(?:(?:[a-zA-Z0-9][a-zA-Z0-9\\-]*)?[a-zA-Z0-9])";
    private static final Pattern DOT_ATOM_TEXT_HOSTNAME = Pattern.compile(LABEL + "(?:\\." + LABEL + ")*");
    private static final Pattern QUOTED_LOCAL_PART =
            Pattern.compile("^\"((?:[^\"\\\\]|\\\\.)*)\"@(.*)", Pattern.DOTALL);
    private static final Pattern IPV4_LIKE = Pattern.compile("^[0-9.]+$");
    private static final Pattern TWO_LETTERS_TWO_DASHES = Pattern.compile("(?!xn)..--", Pattern.CASE_INSENSITIVE);

    private static final String NAME_CHAR = "[\\w!#$%&'*+\\-/=?^_`{|}~]";
    private static final Pattern PRETTY_EMAIL = Pattern.compile(
            "\\s*(?:((?:" + NAME_CHAR + "+\\s+)*" + NAME_CHAR + "+)|\"((?:[^\"]|\\\")+)\")?\\s*<(.+)>\\s*",
            Pattern.UNICODE_CHARACTER_CLASS | Pattern.DOTALL);

    private PyEmail() {
    }

    /** Returns the normalised address ({@code local@domain}), as pydantic stores it. */
    static String validate(String value) throws EmailFailure {
        if (length(value) > MAX_INPUT_LENGTH) {
            throw new EmailFailure("Length must not exceed " + MAX_INPUT_LENGTH + " characters");
        }
        Matcher pretty = PRETTY_EMAIL.matcher(value);
        if (pretty.matches()) {
            value = pretty.group(3);
        }
        return validateAddress(value.strip());
    }

    private static int length(String s) {
        return s.codePointCount(0, s.length());
    }

    private static boolean isAscii(String s) {
        return s.chars().allMatch(c -> c < 128);
    }

    private static String validateAddress(String email) throws EmailFailure {
        String local;
        String domain;
        boolean quoted;
        Matcher q = QUOTED_LOCAL_PART.matcher(email);
        if (q.find()) {
            local = q.group(1).replaceAll("\\\\(.)", "$1");
            domain = q.group(2);
            quoted = true;
        } else {
            String[] parts = email.split("@", -1);
            if (parts.length != 2) {
                throw new EmailFailure("The email address is not valid. It must have exactly one @-sign.");
            }
            local = parts[0];
            domain = parts[1];
            quoted = false;
        }

        String localPart = validateLocalPart(local, quoted);
        if (quoted) {
            throw new EmailFailure("Quoting the part before the @-sign is not allowed here.");
        }
        String lowerLocal = localPart.toLowerCase(Locale.ROOT);
        if (isAscii(localPart) && CASE_INSENSITIVE_MAILBOXES.contains(lowerLocal)) {
            localPart = lowerLocal;
        }

        if (domain.isEmpty()) {
            throw new EmailFailure("There must be something after the @-sign.");
        }
        if (domain.startsWith("[") && domain.endsWith("]")) {
            validateDomainLiteral(domain.substring(1, domain.length() - 1));
            throw new EmailFailure("A bracketed IP address after the @-sign is not allowed here.");
        }
        String[] names = validateDomainName(domain);
        String asciiDomain = names[0];
        String unicodeDomain = names[1];

        String normalized = localPart + "@" + unicodeDomain;
        if (isAscii(localPart)) {
            String asciiEmail = localPart + "@" + asciiDomain;
            if (asciiEmail.length() > EMAIL_MAX_LENGTH) {
                String reason = asciiEmail.equals(normalized) ? lengthReason(asciiEmail, false, EMAIL_MAX_LENGTH)
                        : length(normalized) > EMAIL_MAX_LENGTH ? lengthReason(normalized, true, EMAIL_MAX_LENGTH)
                        : "(when converted to IDNA ASCII)";
                throw new EmailFailure("The email address is too long " + reason + ".");
            }
        }
        if (normalized.getBytes(StandardCharsets.UTF_8).length > EMAIL_MAX_LENGTH) {
            String reason = length(normalized) > EMAIL_MAX_LENGTH ? lengthReason(normalized, true, EMAIL_MAX_LENGTH)
                    : "(when encoded in bytes)";
            throw new EmailFailure("The email address is too long " + reason + ".");
        }
        return normalized;
    }

    private static String lengthReason(String address, boolean utf8, int limit) {
        int diff = length(address) - limit;
        return "(" + (utf8 ? "at least " : "") + diff + " character" + (diff > 1 ? "s" : "") + " too many)";
    }

    // ---------------------------------------------------------------- local part

    private static String validateLocalPart(String local, boolean quoted) throws EmailFailure {
        if (local.isEmpty()) {
            throw new EmailFailure("There must be something before the @-sign.");
        }
        if (length(local) > LOCAL_PART_MAX_LENGTH) {
            throw new EmailFailure("The email address is too long before the @-sign "
                    + lengthReason(local, false, LOCAL_PART_MAX_LENGTH) + ".");
        }
        if (DOT_ATOM_TEXT.matcher(local).matches()) {
            return local;
        }
        boolean validQuoted = false;
        boolean dotAtom = false;
        if (DOT_ATOM_TEXT_INTL.matcher(local).matches()) {
            dotAtom = true;
        } else if (quoted) {
            TreeSet<String> bad = new TreeSet<>();
            local.codePoints().filter(c -> !(c >= 0x20 && c <= 0x7E || c >= 0x80)).forEach(c -> bad.add(display(c)));
            if (!bad.isEmpty()) {
                throw new EmailFailure("The email address contains invalid characters in quotes before the @-sign: "
                        + String.join(", ", bad) + ".");
            }
            validQuoted = true;
        }
        if (dotAtom || validQuoted) {
            local = Normalizer.normalize(local, Normalizer.Form.NFC);
            checkUnsafeChars(local, validQuoted);
            return validQuoted ? "\"" + local.replaceAll("([\"\\\\])", "\\\\$1") + "\"" : local;
        }

        TreeSet<String> bad = new TreeSet<>();
        local.codePoints().forEach(c -> {
            if (!ATEXT_INTL_CHAR.matcher(new String(Character.toChars(c))).matches()) {
                bad.add(display(c));
            }
        });
        if (!bad.isEmpty()) {
            throw new EmailFailure("The email address contains invalid characters before the @-sign: "
                    + String.join(", ", bad) + ".");
        }
        checkDotAtom(local, "An email address cannot start with a %s.",
                "An email address cannot have a %s immediately before the @-sign.", false);
        throw new EmailFailure("The email address contains invalid characters before the @-sign.");
    }

    /** Categories L, N, P and S of Unicode. */
    private static boolean isLetterNumberPunctuationOrSymbol(int c) {
        return switch (Character.getType(c)) {
            case Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
                 Character.MODIFIER_LETTER, Character.OTHER_LETTER, Character.DECIMAL_DIGIT_NUMBER,
                 Character.LETTER_NUMBER, Character.OTHER_NUMBER, Character.CONNECTOR_PUNCTUATION,
                 Character.DASH_PUNCTUATION, Character.START_PUNCTUATION, Character.END_PUNCTUATION,
                 Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
                 Character.OTHER_PUNCTUATION, Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL,
                 Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL -> true;
            default -> false;
        };
    }

    /** Port of {@code safe_character_display}. */
    private static String display(int c) {
        if (c == '\\') {
            return "\"\\\"";
        }
        if (isLetterNumberPunctuationOrSymbol(c)) {
            return c == '\'' ? "\"'\"" : "'" + new String(Character.toChars(c)) + "'";
        }
        String name = Character.getType(c) == Character.CONTROL ? null : Character.getName(c);
        if (name != null && !name.startsWith("UNASSIGNED")) {
            return name;
        }
        return c < 0xFFFF ? String.format("U+%04X", c) : String.format("U+%08X", c);
    }

    private static void checkUnsafeChars(String s, boolean allowSpace) throws EmailFailure {
        TreeSet<Integer> bad = new TreeSet<>();
        int[] cps = s.codePoints().toArray();
        for (int i = 0; i < cps.length; i++) {
            int type = Character.getType(cps[i]);
            if (isLetterNumberPunctuationOrSymbol(cps[i])) {
                continue;
            }
            if (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                    || type == Character.ENCLOSING_MARK) {
                if (i == 0) {
                    bad.add(cps[i]);
                }
            } else if (type == Character.SPACE_SEPARATOR) {
                if (!allowSpace) {
                    bad.add(cps[i]);
                }
            } else {
                bad.add(cps[i]);
            }
        }
        if (!bad.isEmpty()) {
            List<String> shown = bad.stream().map(PyEmail::display).toList();
            throw new EmailFailure("The email address contains unsafe characters: " + String.join(", ", shown) + ".");
        }
    }

    private static void checkDotAtom(String label, String startDescription, String endDescription, boolean hostname)
            throws EmailFailure {
        if (label.endsWith(".")) {
            throw new EmailFailure(String.format(endDescription, "period"));
        }
        if (label.startsWith(".")) {
            throw new EmailFailure(String.format(startDescription, "period"));
        }
        if (label.contains("..")) {
            throw new EmailFailure("An email address cannot have two periods in a row.");
        }
        if (hostname) {
            if (label.endsWith("-")) {
                throw new EmailFailure(String.format(endDescription, "hyphen"));
            }
            if (label.startsWith("-")) {
                throw new EmailFailure(String.format(startDescription, "hyphen"));
            }
            if (label.contains(".-") || label.contains("-.")) {
                throw new EmailFailure("An email address cannot have a period and a hyphen next to each other.");
            }
        }
    }

    // ---------------------------------------------------------------- domain

    /** Returns {ascii domain, unicode domain}. */
    private static String[] validateDomainName(String domain) throws EmailFailure {
        TreeSet<String> bad = new TreeSet<>();
        domain.codePoints().forEach(c -> {
            if (!HOSTNAME_CHAR.matcher(new String(Character.toChars(c))).matches()) {
                bad.add(display(c));
            }
        });
        if (!bad.isEmpty()) {
            throw new EmailFailure("The part after the @-sign contains invalid characters: " + String.join(", ", bad) + ".");
        }
        checkUnsafeChars(domain, false);

        domain = Normalizer.normalize(domain.toLowerCase(Locale.ROOT), Normalizer.Form.NFKC);

        checkDotAtom(domain, "An email address cannot have a %s immediately after the @-sign.",
                "An email address cannot end with a %s.", true);
        for (String label : domain.split("\\.", -1)) {
            if (TWO_LETTERS_TWO_DASHES.matcher(label).lookingAt()) {
                throw new EmailFailure("An email address cannot have two letters followed by two dashes immediately "
                        + "after the @-sign or after a period, except Punycode.");
            }
        }

        String asciiDomain;
        if (DOT_ATOM_TEXT_HOSTNAME.matcher(domain).matches()) {
            asciiDomain = domain;
        } else {
            try {
                asciiDomain = IDN.toASCII(domain, IDN.ALLOW_UNASSIGNED);
            } catch (IllegalArgumentException e) {
                throw new EmailFailure("The part after the @-sign contains invalid characters (" + e.getMessage() + ").");
            }
            if (!DOT_ATOM_TEXT_HOSTNAME.matcher(asciiDomain).matches()) {
                throw new EmailFailure("The email address contains invalid characters after the @-sign after IDNA encoding.");
            }
        }
        if (asciiDomain.length() > DOMAIN_MAX_LENGTH) {
            throw new EmailFailure("The email address is too long after the @-sign "
                    + lengthReason(asciiDomain, false, DOMAIN_MAX_LENGTH) + ".");
        }
        for (String label : asciiDomain.split("\\.", -1)) {
            if (label.length() > DNS_LABEL_LENGTH_LIMIT) {
                throw new EmailFailure("After the @-sign, periods cannot be separated by so many characters "
                        + lengthReason(label, false, DNS_LABEL_LENGTH_LIMIT) + ".");
            }
        }
        if (!asciiDomain.contains(".")) {
            throw new EmailFailure("The part after the @-sign is not valid. It should have a period.");
        }
        char last = asciiDomain.charAt(asciiDomain.length() - 1);
        if (!(last >= 'a' && last <= 'z' || last >= 'A' && last <= 'Z')) {
            throw new EmailFailure("The part after the @-sign is not valid. It is not within a valid top-level domain.");
        }
        for (String special : SPECIAL_USE) {
            if (asciiDomain.equals(special) || asciiDomain.endsWith("." + special)) {
                throw new EmailFailure("The part after the @-sign is a special-use or reserved name that cannot be used with email.");
            }
        }
        return new String[] {asciiDomain, domain};
    }

    private static void validateDomainLiteral(String literal) throws EmailFailure {
        if (IPV4_LIKE.matcher(literal).matches()) {
            String[] octets = literal.split("\\.", -1);
            boolean valid = octets.length == 4;
            for (String octet : octets) {
                valid &= octet.matches("\\d{1,3}") && Integer.parseInt(octet) <= 255;
            }
            if (!valid) {
                throw new EmailFailure("The address in brackets after the @-sign is not valid: It is not an IPv4 "
                        + "address or is missing an address literal tag.");
            }
            return;
        }
        if (literal.startsWith("IPv6:")) {
            return;
        }
        if (!literal.contains(":")) {
            throw new EmailFailure("The part after the @-sign in brackets is not an IPv4 address and has no address literal tag.");
        }
        throw new EmailFailure("The part after the @-sign contains an invalid address literal tag in brackets.");
    }
}
