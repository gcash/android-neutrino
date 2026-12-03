package cash.bchd.android_neutrino.wallet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class TokenAmountsTest {

    @Test
    public void readsAmountsInTheTokensDecimals() {
        assertEquals(Long.valueOf(125050), TokenAmounts.parse("1250.50", 2));
        assertEquals(Long.valueOf(125050), TokenAmounts.parse("1250,5", 2));
        assertEquals(Long.valueOf(50), TokenAmounts.parse(".5", 2));
        assertEquals(Long.valueOf(7), TokenAmounts.parse("7", 0));
        assertEquals(Long.valueOf(700), TokenAmounts.parse("7.", 2));
        assertEquals(Long.valueOf(Long.MAX_VALUE), TokenAmounts.parse("9223372036854775807", 0));
        assertEquals(Long.valueOf(0), TokenAmounts.parse("0", 8));
    }

    @Test
    public void refusesWhatIsntAnAmountOfTheToken() {
        assertNull(TokenAmounts.parse("1.5", 0));
        assertNull(TokenAmounts.parse("1.001", 2));
        assertNull(TokenAmounts.parse("-1", 2));
        assertNull(TokenAmounts.parse("1,000.5", 2));
        assertNull(TokenAmounts.parse("1e3", 2));
        assertNull(TokenAmounts.parse("", 2));
        assertNull(TokenAmounts.parse(".", 2));
        assertNull(TokenAmounts.parse(null, 2));
        assertNull(TokenAmounts.parse("9223372036854775808", 0));
        assertNull(TokenAmounts.parse("92233720368547758.08", 2));
    }

    @Test
    public void writesWhatItReads() {
        assertEquals("1250.5", TokenAmounts.plain(125050, 2));
        assertEquals("7", TokenAmounts.plain(7, 0));
        assertEquals("0.00000001", TokenAmounts.plain(1, 8));
        assertEquals("0", TokenAmounts.plain(0, 2));
        for (long units : new long[]{0, 1, 99, 100, 125050, Long.MAX_VALUE}) {
            for (int decimals : new int[]{0, 2, 8, 18}) {
                assertEquals(Long.valueOf(units), TokenAmounts.parse(TokenAmounts.plain(units, decimals), decimals));
            }
        }
    }
}
