package cash.bchd.android_neutrino.wallet;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * PaymentLink is a payment link as BIP 21 and CHIP-2023-05-PayPro write one, read for what the
 * wallet pays: an address and, as the link has them, BCH, CashTokens of a category (a fungible
 * amount or an NFT's commitment), a message, a label, a payment request URL and an expiration.
 *
 * It reads what Cashonize, Paytaca and Selene write: BIP 21's amount and message beside PayPro's
 * s and m, the fungible amount as f or as ft, which older requests use, and PayPro's uppercase
 * form for QR codes, in which ":" begins the parameters, "-" stands for "=" and "+" for "&". Each
 * parameter is split from the others before it's percent-decoded, so that an encoded "&" or "="
 * in a message stays in it.
 *
 * A link it can't pay as it asks fails to parse with the reason, so that it's never paid as
 * something else: a bitcoin: link, which is BTC's, one with a parameter twice, an amount that
 * isn't one, both s and amount, both m and message, a token parameter without its category, a
 * requirement (req-) it doesn't know, or that has expired.
 */
public final class PaymentLink {

    /** Problem is why a link can't be paid as it asks. */
    public enum Problem {
        /**
         * The link is bitcoin:, a BTC one, whose address can be a legacy one that BCH takes too,
         * and whose amount is BTC.
         */
        BTC_LINK,
        /** A parameter appears twice, which could have one wallet pay another payment. */
        REPEATED_PARAMETER,
        /** An amount, s or amount, isn't a number of satoshis or of BCH. */
        INVALID_AMOUNT,
        /** Both s and amount ask for BCH. */
        CONFLICTING_AMOUNTS,
        /** Both m and message give a message. */
        CONFLICTING_MESSAGES,
        /** The category isn't 32 bytes in hex. */
        INVALID_CATEGORY,
        /** The fungible amount isn't a whole number of token units, or is more than can exist. */
        INVALID_FUNGIBLE_AMOUNT,
        /** The NFT commitment isn't hex. */
        INVALID_COMMITMENT,
        /** A fungible amount or an NFT is asked for without the category. */
        TOKENS_WITHOUT_CATEGORY,
        /** The expiration isn't a time. */
        INVALID_EXPIRATION,
        /** The link has expired. */
        EXPIRED,
        /** The link requires a parameter the wallet doesn't understand. */
        REQUIRED_PARAMETER,
    }

    /** ParseException says why a link can't be paid as it asks. */
    public static final class ParseException extends Exception {
        public final Problem problem;
        /** The parameter a REQUIRED_PARAMETER problem names, else null. */
        public final String parameter;

        ParseException(Problem problem, String parameter) {
            super(parameter == null ? problem.name() : problem.name() + " " + parameter);
            this.problem = problem;
            this.parameter = parameter;
        }

        ParseException(Problem problem) {
            this(problem, null);
        }
    }

    /** The most fungible tokens a category can have, as consensus caps it. */
    public static final long MAX_FUNGIBLE_AMOUNT = Long.MAX_VALUE;

    private static final String BTC_SCHEME = "bitcoin:";
    private static final String[] SCHEMES = {"bitcoincash:", BTC_SCHEME, "bchtest:", "bchreg:"};
    private static final Pattern ALPHANUMERIC =
            Pattern.compile("^(BITCOINCASH|BITCOIN|BCHTEST|BCHREG):[A-Z0-9 $%*+\\-./:]*$");
    private static final Pattern HEX = Pattern.compile("^([0-9a-f]{2})*$");
    private static final Pattern CATEGORY = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern DIGITS = Pattern.compile("^[0-9]+$");
    private static final Pattern BCH = Pattern.compile("^([0-9]*)(\\.([0-9]*))?$");
    private static final long SATOSHIS_PER_BCH = 100_000_000L;
    private static final long MAX_SATOSHIS = 21_000_000L * SATOSHIS_PER_BCH;

    /** The scheme, lowercased, with its colon, as "bitcoincash:". */
    public final String scheme;
    /** The address, without the scheme, as the link writes it; empty for one with only r. */
    public final String address;
    /** The BCH asked for, in satoshis, from s or amount, or null. */
    public final Long satoshis;
    /** The message for the payer, from m or message, or null. */
    public final String message;
    /** The label of the payee, or null. */
    public final String label;
    /** The payment request URL, as the link writes it, or null. */
    public final String r;
    /** The token category asked for, in lowercase hex, or null. */
    public final String category;
    /** The fungible amount asked for, in the token's base units, or null. */
    public final Long fungible;
    /** The NFT commitment asked for, in lowercase hex, "" for an empty one, or null for none. */
    public final String commitment;
    /** When the link expires, in seconds since 1970, or null. */
    public final Long expires;

    private PaymentLink(String scheme, String address, Long satoshis, String message, String label,
                        String r, String category, Long fungible, String commitment, Long expires) {
        this.scheme = scheme;
        this.address = address;
        this.satoshis = satoshis;
        this.message = message;
        this.label = label;
        this.r = r;
        this.category = category;
        this.fungible = fungible;
        this.commitment = commitment;
        this.expires = expires;
    }

    /**
     * fullAddress returns the address as a field shows it: a CashAddr one with its prefix, the
     * link's scheme, as one typed or scanned bare has it, and a legacy one, which has none, or
     * none, as it is.
     */
    public String fullAddress() {
        if (address.isEmpty() || address.indexOf(':') >= 0
                || "qpzr".indexOf(Character.toLowerCase(address.charAt(0))) < 0) {
            return address;
        }
        return scheme + address;
    }

    /** requestsTokens returns whether the link asks for CashTokens. */
    public boolean requestsTokens() {
        return category != null;
    }

    /**
     * isLink returns whether text starts as a payment link does, with a scheme the wallet knows,
     * whatever follows, so that text that isn't one can be taken for a plain address.
     */
    public static boolean isLink(String text) {
        return text != null && schemeOf(text.toLowerCase(Locale.ROOT)) != null;
    }

    /**
     * hasParameters returns whether text is a payment link with parameters, in either form, as
     * one pasted whole has, where an address typed in has none.
     */
    public static boolean hasParameters(String text) {
        if (!isLink(text)) {
            return false;
        }
        String trimmed = text.trim();
        if (ALPHANUMERIC.matcher(trimmed).matches()) {
            trimmed = fromAlphanumeric(trimmed);
        }
        return trimmed.indexOf('?') >= 0;
    }

    /**
     * parse reads text as a payment link at nowSeconds, since 1970, or returns null when it isn't
     * one, as a plain address. It throws when it is one but can't be paid as it asks.
     */
    public static PaymentLink parse(String text, long nowSeconds) throws ParseException {
        if (text == null) {
            return null;
        }
        text = text.trim();
        // PayPro's uppercase form for QR codes, whose letters were all capitals, with any capital
        // in a message percent-encoded, so lowercasing loses nothing.
        if (ALPHANUMERIC.matcher(text).matches()) {
            text = fromAlphanumeric(text);
        }

        // The scheme's case doesn't matter, and QR codes often write links in capitals. It's
        // lowercased without the phone's language, since in Turkish a capital I lowercases to a
        // dotless i.
        String scheme = schemeOf(text.toLowerCase(Locale.ROOT));
        if (scheme == null) {
            return null;
        }
        // Known so that it's refused rather than taken for an address.
        if (scheme.equals(BTC_SCHEME)) {
            throw new ParseException(Problem.BTC_LINK);
        }
        String rest = text.substring(scheme.length());
        int question = rest.indexOf('?');
        String address = question < 0 ? rest : rest.substring(0, question);
        String query = question < 0 ? "" : rest.substring(question + 1);

        Long satoshis = null;
        String message = null;
        String label = null;
        String r = null;
        String category = null;
        Long fungible = null;
        String commitment = null;
        Long expires = null;
        Set<String> seen = new HashSet<>();
        Set<String> required = new TreeSet<>();
        boolean hasAmount = false;
        boolean hasS = false;
        boolean hasM = false;
        boolean hasMessage = false;
        for (String pair : query.split("&", -1)) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String key = decode(eq < 0 ? pair : pair.substring(0, eq)).toLowerCase(Locale.ROOT);
            String value = eq < 0 ? "" : decode(pair.substring(eq + 1));
            if (!seen.add(key)) {
                throw new ParseException(Problem.REPEATED_PARAMETER);
            }
            switch (key) {
                case "amount":
                    hasAmount = true;
                    satoshis = bchToSatoshis(value);
                    break;
                case "s":
                    hasS = true;
                    if (!DIGITS.matcher(value).matches()) {
                        throw new ParseException(Problem.INVALID_AMOUNT);
                    }
                    satoshis = parseBounded(value, MAX_SATOSHIS, Problem.INVALID_AMOUNT);
                    break;
                case "message":
                    hasMessage = true;
                    message = value;
                    break;
                case "m":
                    hasM = true;
                    message = value;
                    break;
                case "label":
                    label = value;
                    break;
                case "r":
                    r = value;
                    break;
                case "c":
                    String c = value.toLowerCase(Locale.ROOT);
                    if (!CATEGORY.matcher(c).matches()) {
                        throw new ParseException(Problem.INVALID_CATEGORY);
                    }
                    category = c;
                    break;
                case "f":
                case "ft":
                    if (fungible != null) {
                        throw new ParseException(Problem.REPEATED_PARAMETER);
                    }
                    if (!DIGITS.matcher(value).matches()) {
                        throw new ParseException(Problem.INVALID_FUNGIBLE_AMOUNT);
                    }
                    fungible = parseBounded(value, MAX_FUNGIBLE_AMOUNT, Problem.INVALID_FUNGIBLE_AMOUNT);
                    break;
                case "n":
                    String n = value.toLowerCase(Locale.ROOT);
                    if (!HEX.matcher(n).matches()) {
                        throw new ParseException(Problem.INVALID_COMMITMENT);
                    }
                    commitment = n;
                    break;
                case "e":
                    if (!DIGITS.matcher(value).matches()) {
                        throw new ParseException(Problem.INVALID_EXPIRATION);
                    }
                    expires = parseBounded(value, Long.MAX_VALUE, Problem.INVALID_EXPIRATION);
                    break;
                default:
                    // t and the parameters the wallet doesn't know are ignored, but one that's
                    // required refuses the link, as BIP 21 has it.
                    if (key.startsWith("req-")) {
                        required.add(key.substring("req-".length()));
                    }
            }
        }
        if (hasAmount && hasS) {
            throw new ParseException(Problem.CONFLICTING_AMOUNTS);
        }
        if (hasM && hasMessage) {
            throw new ParseException(Problem.CONFLICTING_MESSAGES);
        }
        if ((fungible != null || commitment != null) && category == null) {
            throw new ParseException(Problem.TOKENS_WITHOUT_CATEGORY);
        }
        if (!required.isEmpty()) {
            throw new ParseException(Problem.REQUIRED_PARAMETER, required.iterator().next());
        }
        if (expires != null && expires <= nowSeconds) {
            throw new ParseException(Problem.EXPIRED);
        }
        // f=0 asks for no amount, as Cashonize and Paytaca read it.
        if (fungible != null && fungible == 0) {
            fungible = null;
        }
        return new PaymentLink(scheme, address, satoshis, message, label, r, category, fungible,
                commitment, expires);
    }

    // fromAlphanumeric turns a link in PayPro's uppercase form into the usual one: the first ":"
    // after the scheme's begins the parameters, "+" separates them, and the first "-" of each
    // separates its key from its value, as a value, a message, can hold "-" of its own. A message
    // has its capitals percent-encoded, so lowercasing loses nothing.
    static String fromAlphanumeric(String text) {
        int colon = text.indexOf(':');
        String rest = text.substring(colon + 1);
        int query = rest.indexOf(':');
        if (query >= 0) {
            StringBuilder params = new StringBuilder();
            for (String param : rest.substring(query + 1).split("\\+", -1)) {
                if (params.length() > 0) {
                    params.append('&');
                }
                int dash = param.indexOf('-');
                params.append(dash < 0 ? param : param.substring(0, dash) + "=" + param.substring(dash + 1));
            }
            rest = rest.substring(0, query) + "?" + params;
        }
        return (text.substring(0, colon + 1) + rest).toLowerCase(Locale.ROOT);
    }

    // schemeOf returns the scheme lowercased text starts with, or null.
    private static String schemeOf(String lowered) {
        for (String scheme : SCHEMES) {
            if (lowered.startsWith(scheme)) {
                return scheme;
            }
        }
        return null;
    }

    // decode percent-decodes s as UTF-8, with "+" as a space, as links written for HTML forms
    // have it, leaving a "%" that doesn't begin an escape as it is.
    static String decode(String s) {
        byte[] out = new byte[s.length()];
        int n = 0;
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '%' && i + 2 < s.length() && isHex(s.charAt(i + 1)) && isHex(s.charAt(i + 2))) {
                out[n++] = (byte) Integer.parseInt(s.substring(i + 1, i + 3), 16);
                i += 2;
                continue;
            }
            if (n > 0) {
                text.append(new String(out, 0, n, StandardCharsets.UTF_8));
                n = 0;
            }
            text.append(ch == '+' ? ' ' : ch);
        }
        if (n > 0) {
            text.append(new String(out, 0, n, StandardCharsets.UTF_8));
        }
        return text.toString();
    }

    private static boolean isHex(char ch) {
        return (ch >= '0' && ch <= '9') || (ch >= 'a' && ch <= 'f') || (ch >= 'A' && ch <= 'F');
    }

    // bchToSatoshis reads a BIP 21 amount, in BCH, exactly, refusing more than 8 decimals.
    private static long bchToSatoshis(String value) throws ParseException {
        if (!BCH.matcher(value).matches() || value.equals(".") || value.isEmpty()) {
            throw new ParseException(Problem.INVALID_AMOUNT);
        }
        BigDecimal satoshis;
        try {
            satoshis = new BigDecimal(value.startsWith(".") ? "0" + value : value)
                    .movePointRight(8);
        } catch (NumberFormatException e) {
            throw new ParseException(Problem.INVALID_AMOUNT);
        }
        if (satoshis.stripTrailingZeros().scale() > 0
                || satoshis.compareTo(BigDecimal.valueOf(MAX_SATOSHIS)) > 0) {
            throw new ParseException(Problem.INVALID_AMOUNT);
        }
        return satoshis.longValueExact();
    }

    // parseBounded reads digits as a number no larger than max.
    private static long parseBounded(String digits, long max, Problem problem) throws ParseException {
        try {
            long v = Long.parseLong(digits);
            if (v > max) {
                throw new ParseException(problem);
            }
            return v;
        } catch (NumberFormatException e) {
            throw new ParseException(problem);
        }
    }
}
