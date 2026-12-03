package cash.bchd.android_neutrino.wallet;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.util.Currency;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * ExchangeRates fetches the price of BCH in fiat currencies from BitPay, or from Coinbase when
 * BitPay is unavailable, and refreshes it every five minutes, or every 30 seconds until it has
 * any, as amounts can't be in the fiat currency until then.
 */
public class ExchangeRates {
    private static ExchangeRates instance;
    private static final String BITPAY_ENDPOINT = "https://bitpay.com/rates/BCH";
    private static final String COINBASE_ENDPOINT = "https://api.coinbase.com/v2/exchange-rates?currency=BCH";
    private static final int TIMEOUT_MILLIS = 15000;

    // The price of one BCH in each fiat currency, by ISO 4217 code.
    private volatile Map<String, Double> rates;

    private ExchangeRates() {
        startExchangeRateService();
    }

    /**
     * start returns the exchange rates, which it starts to fetch every five minutes the first
     * time, so that they are fetched once however often the main screen is created again.
     */
    public static synchronized ExchangeRates start() {
        if (instance == null) {
            instance = new ExchangeRates();
        }
        return instance;
    }

    public static ExchangeRates getInstance() {
        return instance;
    }

    // How long it waits to fetch the rates again, once it has some, and until it has any.
    static final long REFRESH_MILLIS = TimeUnit.MINUTES.toMillis(5);
    static final long RETRY_MILLIS = TimeUnit.SECONDS.toMillis(30);

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    // Each fetch is timed from the end of the one before, as at a fixed rate the fetches that a
    // cached process missed would all run at once when it runs again.
    private void startExchangeRateService() {
        scheduler.schedule(this::fetchAndSchedule, RETRY_MILLIS, TimeUnit.MILLISECONDS);
    }

    private void fetchAndSchedule() {
        try {
            rates = fetchRates();
        } catch (Exception e) {
            e.printStackTrace();
        }
        scheduler.schedule(this::fetchAndSchedule, nextFetchMillis(rates != null), TimeUnit.MILLISECONDS);
    }

    /**
     * nextFetchMillis returns how long to wait to fetch the rates again: soon until there are
     * any, and then only to keep them fresh.
     */
    static long nextFetchMillis(boolean haveRates) {
        return haveRates ? REFRESH_MILLIS : RETRY_MILLIS;
    }

    /**
     * Fetch the price of one BCH in each fiat currency.
     */
    static Map<String, Double> fetchRates() throws IOException, JSONException {
        try {
            return parseBitPayRates(readJsonFromUrl(BITPAY_ENDPOINT));
        } catch (IOException | JSONException e) {
            return parseCoinbaseRates(readJsonFromUrl(COINBASE_ENDPOINT));
        }
    }

    /**
     * Parse BitPay's rates, {"data":[{"code":"USD","name":"US Dollar","rate":271.31},...]}.
     */
    static Map<String, Double> parseBitPayRates(JSONObject json) throws JSONException {
        JSONArray data = json.getJSONArray("data");
        Map<String, Double> rates = new HashMap<>();
        for (int i = 0; i < data.length(); i++) {
            JSONObject rate = data.getJSONObject(i);
            rates.put(rate.getString("code"), rate.getDouble("rate"));
        }
        return rates;
    }

    /**
     * Parse Coinbase's rates, {"data":{"currency":"BCH","rates":{"USD":"274.07",...}}}.
     */
    static Map<String, Double> parseCoinbaseRates(JSONObject json) throws JSONException {
        JSONObject data = json.getJSONObject("data").getJSONObject("rates");
        Map<String, Double> rates = new HashMap<>();
        Iterator<String> codes = data.keys();
        while (codes.hasNext()) {
            String code = codes.next();
            try {
                rates.put(code, Double.parseDouble(data.getString(code)));
            } catch (NumberFormatException e) {
                // Leave out a rate that is not a number.
            }
        }
        return rates;
    }

    private static String readAll(Reader rd) throws IOException {
        StringBuilder sb = new StringBuilder();
        int cp;
        while ((cp = rd.read()) != -1) {
            sb.append((char) cp);
        }
        return sb.toString();
    }

    public static JSONObject readJsonFromUrl(String url) throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(TIMEOUT_MILLIS);
        connection.setReadTimeout(TIMEOUT_MILLIS);
        connection.setRequestProperty("Accept", "application/json");
        try {
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IOException(url + " returned HTTP " + connection.getResponseCode());
            }
            try (InputStream is = connection.getInputStream()) {
                BufferedReader rd = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                return new JSONObject(readAll(rd));
            }
        } finally {
            connection.disconnect();
        }
    }

    // The price of one BCH in the currency.
    private double rate(Currency currencyCode) throws Exception {
        Map<String, Double> current = rates;
        if (current == null) {
            throw new Exception("The exchange rates are not loaded yet");
        }
        Double rate = current.get(currencyCode.getCurrencyCode());
        if (rate == null || rate <= 0) {
            throw new Exception("There is no exchange rate for " + currencyCode.getCurrencyCode());
        }
        return rate;
    }

    /**
     * hasRate returns whether there is a rate for the currency yet, which there isn't before the
     * rates were fetched, as when the phone started offline, or for a currency they leave out.
     */
    public static boolean hasRate(Currency currencyCode) {
        ExchangeRates rates = instance;
        if (rates == null) {
            return false;
        }
        try {
            rates.rate(currencyCode);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * formattedOrEmpty returns what the amount is worth in the currency, with its symbol, or
     * nothing if there is no rate for it yet, for where the fiat value only goes with an amount in
     * BCH, which needs none.
     */
    public static String formattedOrEmpty(Amount bchAmount, Currency currencyCode) {
        ExchangeRates rates = instance;
        if (rates == null) {
            return "";
        }
        try {
            return rates.getFormattedAmountInFiat(bchAmount, currencyCode);
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * getFormattedAmountInFiat returns what the amount is worth in the currency, for reading: with
     * the currency's symbol and two decimals, grouped as the phone's language groups numbers, as
     * token amounts are.
     */
    public String getFormattedAmountInFiat(Amount bchAmount, Currency currencyCode) throws Exception {
        return currencyCode.getSymbol() + shown(rate(currencyCode), bchAmount);
    }

    /**
     * getAmountInFiat returns what the amount is worth in the currency, with two decimals and
     * without the currency's symbol, as the amount fields show and read amounts.
     */
    public String getAmountInFiat(Amount bchAmount, Currency currencyCode) throws Exception {
        return fiat(rate(currencyCode), bchAmount);
    }

    static String fiat(double rate, Amount bchAmount) {
        return Amount.localize(value(rate, bchAmount).toPlainString());
    }

    // shown writes what the amount is worth with two decimals, grouped, for reading only, as the
    // amount fields don't read grouped numbers back.
    static String shown(double rate, Amount bchAmount) {
        NumberFormat format = NumberFormat.getNumberInstance();
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return format.format(value(rate, bchAmount));
    }

    // value returns what the amount is worth at the rate, rounded half up to two decimals.
    private static BigDecimal value(double rate, Amount bchAmount) {
        return BigDecimal.valueOf(rate).multiply(BigDecimal.valueOf(bchAmount.getSatoshis(), 8))
                .setScale(2, RoundingMode.HALF_UP);
    }

    public double convertToBCH(double amount, Currency currencyCode) throws Exception {
        return round(amount / rate(currencyCode), 8);
    }

    /**
     * fetch fetches the rates now, as when the main screen opens. It blocks, so it's not for the
     * main thread.
     */
    public void fetch() throws IOException, JSONException {
        rates = fetchRates();
    }

    private static double round(double value, int places) {
        if (places < 0) throw new IllegalArgumentException();

        long factor = (long) Math.pow(10, places);
        value = value * factor;
        long tmp = Math.round(value);
        return (double) tmp / factor;
    }
}
