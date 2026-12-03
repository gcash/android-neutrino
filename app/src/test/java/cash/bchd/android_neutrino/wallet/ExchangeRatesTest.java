package cash.bchd.android_neutrino.wallet;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class ExchangeRatesTest {

    @Test
    public void parsesBitPayRates() throws Exception {
        JSONObject json = new JSONObject("{\"data\":[{\"code\":\"BCH\",\"name\":\"Bitcoin Cash\",\"rate\":1},"
                + "{\"code\":\"USD\",\"name\":\"US Dollar\",\"rate\":271.31},"
                + "{\"code\":\"EUR\",\"name\":\"Eurozone Euro\",\"rate\":242.35}]}");
        Map<String, Double> rates = ExchangeRates.parseBitPayRates(json);
        assertEquals(271.31, rates.get("USD"), 0);
        assertEquals(242.35, rates.get("EUR"), 0);
        assertEquals(3, rates.size());
    }

    @Test
    public void parsesCoinbaseRates() throws Exception {
        JSONObject json = new JSONObject("{\"data\":{\"currency\":\"BCH\",\"rates\":"
                + "{\"USD\":\"274.07\",\"EUR\":\"244.94\",\"JPY\":\"42992.2591139337\",\"BAD\":\"n/a\"}}}");
        Map<String, Double> rates = ExchangeRates.parseCoinbaseRates(json);
        assertEquals(274.07, rates.get("USD"), 0);
        assertEquals(42992.2591139337, rates.get("JPY"), 0);
        assertFalse(rates.containsKey("BAD"));
    }

    @Test
    public void writesFiatAmountsWithTwoDecimals() {
        InLocale.run("en-US", () -> assertEquals("135.66", ExchangeRates.fiat(271.31, new Amount(50000000))));
        InLocale.run("de-DE", () -> assertEquals("135,66", ExchangeRates.fiat(271.31, new Amount(50000000))));
        InLocale.run("ar-EG", () -> assertEquals("12.00", ExchangeRates.fiat(240, new Amount(5000000))));
        // In plain notation, where String.valueOf would write 1.0E7.
        InLocale.run("en-US", () -> assertEquals("10000000.00", ExchangeRates.fiat(500, new Amount(2000000000000L))));
    }

    @Test
    public void groupsFiatAmountsForReading() {
        InLocale.run("en-US", () -> assertEquals("10,000,000.00", ExchangeRates.shown(500, new Amount(2000000000000L))));
        InLocale.run("de-DE", () -> assertEquals("10.000.000,00", ExchangeRates.shown(500, new Amount(2000000000000L))));
        InLocale.run("en-US", () -> assertEquals("135.66", ExchangeRates.shown(271.31, new Amount(50000000))));
        InLocale.run("en-US", () -> assertEquals("0.01", ExchangeRates.shown(271.31, new Amount(3000))));
        InLocale.run("en-US", () -> assertEquals("-1,356.55", ExchangeRates.shown(271.31, new Amount(-500000000))));
    }

    @Test
    public void fetchesSoonUntilItHasRates() {
        assertEquals(30_000, ExchangeRates.nextFetchMillis(false));
        assertEquals(300_000, ExchangeRates.nextFetchMillis(true));
    }
}
