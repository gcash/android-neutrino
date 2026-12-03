package cash.bchd.android_neutrino.wallet;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * TokenAmounts reads and writes a fungible amount of a token as the send screen's field has it:
 * a plain number in the token's decimals, with no grouping, read exactly into base units.
 */
public final class TokenAmounts {

    private TokenAmounts() {
    }

    /**
     * parse reads text, a number with "." or "," before its decimals, as base units of a token
     * with decimals, or returns null for text that isn't one, has more decimals than the token,
     * is negative, or is more than a category can hold.
     */
    public static Long parse(String text, int decimals) {
        if (text == null) {
            return null;
        }
        String number = text.trim().replace(',', '.');
        if (number.isEmpty() || number.equals(".") || !number.matches("[0-9]*(\\.[0-9]*)?")) {
            return null;
        }
        BigDecimal units = new BigDecimal(number.startsWith(".") ? "0" + number : number).movePointRight(decimals);
        if (units.stripTrailingZeros().scale() > 0) {
            return null;
        }
        BigInteger whole = units.toBigIntegerExact();
        if (whole.bitLength() > 63) {
            return null;
        }
        return whole.longValueExact();
    }

    /**
     * plain writes base units of a token with decimals as parse reads them: digits, with "."
     * before as many decimals as the amount needs.
     */
    public static String plain(long units, int decimals) {
        return new BigDecimal(BigInteger.valueOf(units), decimals).stripTrailingZeros().toPlainString();
    }
}
