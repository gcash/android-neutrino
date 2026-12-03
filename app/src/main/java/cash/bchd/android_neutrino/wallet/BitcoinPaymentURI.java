package cash.bchd.android_neutrino.wallet;

import java.io.UnsupportedEncodingException;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Map;

/**
 * Java library to handle Bitcoin payment URI.
 * This library is based on the specification at the BIP 21. It writes the links the wallet hands
 * out; PaymentLink reads the links it's handed.
 *
 * The BIT is available at: https://github.com/bitcoin/bips/blob/master/bip-0021.mediawiki
 */

public class BitcoinPaymentURI {

    public static String SCHEME = "bitcoincash:";
    private static final String PARAMETER_AMOUNT = "amount";
    private static final String PARAMETER_LABEL = "label";
    private static final String PARAMETER_MESSAGE = "message";
    private static final String PARAMTER_R = "r";

    private final String address;
    private final HashMap<String, Parameter> parameters;

    private BitcoinPaymentURI(Builder builder) {
        this.address = builder.address;

        parameters = new HashMap<String, Parameter>();

        if (builder.amount != null) {
            // Plain decimal notation, since String.valueOf writes 0.0001 as
            // 1.0E-4, which wallets don't accept as an amount.
            String amount = BigDecimal.valueOf(builder.amount).stripTrailingZeros().toPlainString();
            parameters.put(PARAMETER_AMOUNT, new Parameter(amount, false));
        }

        if (builder.label != null) {
            parameters.put(PARAMETER_LABEL, new Parameter(builder.label, false));
        }

        if (builder.message != null) {
            parameters.put(PARAMETER_MESSAGE, new Parameter(builder.message, false));
        }

        if (builder.r != null) {
            parameters.put(PARAMTER_R, new Parameter(builder.r, false));
        }

        if (builder.otherParameters != null) {
            parameters.putAll(builder.otherParameters);
        }
    }

    /**
     * Gets the URI Bitcoin address.
     *
     * @return the URI Bitcoin address.
     */

    public String getAddress() {
        return address;
    }

    /**
     * Gets the URI.
     *
     * @return a string with the URI. This string can be used to make a Bitcoin payment.
     */

    public String getURI() {
        String queryParameters = null;
        try {
            for (Map.Entry<String, Parameter> entry : parameters.entrySet()) {
                if (queryParameters == null) {
                    if (entry.getValue().isRequired()) {
                        queryParameters = String.format("req-%s=%s", URLEncoder.encode(entry.getKey(), "UTF-8").replace("+", "%20"), URLEncoder.encode(entry.getValue().getValue(), "UTF-8").replace("+", "%20"));

                        continue;
                    }

                    queryParameters = String.format("%s=%s", URLEncoder.encode(entry.getKey(), "UTF-8").replace("+", "%20"), URLEncoder.encode(entry.getValue().getValue(), "UTF-8").replace("+", "%20"));

                    continue;
                }

                if (entry.getValue().isRequired()) {
                    queryParameters = String.format("%s&req-%s=%s", queryParameters, URLEncoder.encode(entry.getKey(), "UTF-8").replace("+", "%20"), URLEncoder.encode(entry.getValue().getValue(), "UTF-8").replace("+", "%20"));

                    continue;
                }

                queryParameters = String.format("%s&%s=%s", queryParameters, URLEncoder.encode(entry.getKey(), "UTF-8").replace("+", "%20"), URLEncoder.encode(entry.getValue().getValue(), "UTF-8").replace("+", "%20"));
            }

        } catch (UnsupportedEncodingException e) {
            e.printStackTrace();

            return null;
        }

        return String.format("%s%s%s", SCHEME, getAddress(), queryParameters == null ? "" : String.format("?%s", queryParameters));
    }

    public static class Builder{

        private String address;
        private Double amount;
        private String label;
        private String message;
        private String r;
        private HashMap<String, Parameter> otherParameters;

        /**
         * Returns a builder for the Bitcoin payment URI.
         */

        public Builder() {
        }

        /**
         * Adds the address to the builder.
         *
         * @param address The address.
         *
         * @return the builder with the address.
         */

        public Builder address(String address) {
            this.address = address;

            return this;
        }

        /**
         * Adds the amount to the builder.
         *
         * @param amount The amount.
         *
         * @return the builder with the amount.
         */

        public Builder amount(Double amount) {
            this.amount = amount;

            return this;
        }

        /**
         * Adds the label to the builder.
         *
         * @param label The label.
         *
         * @return the builder with the label.
         */

        public Builder label(String label) {
            this.label = label;

            return this;
        }

        /**
         * Adds the message to the builder.
         *
         * @param message The message.
         *
         * @return the builder with the message.
         */

        public Builder message(String message) {
            this.message = message;

            return this;
        }

        /**
         * Adds the message to the builder.
         *
         * @param r The payment request URL.
         *
         * @return the builder with the URL.
         */

        public Builder r(String r) {
            this.r = r;

            return this;
        }

        /**
         * Adds a parameter to the builder.
         *
         * @param key The parameter.
         * @param value The value.
         *
         * @return the builder with the parameter.
         */

        public Builder parameter(String key, String value) {
            if (otherParameters == null) {
                otherParameters = new HashMap<String, Parameter>();
            }

            if (key.startsWith("req-")) {
                otherParameters.put(key.replace("req-", ""), new Parameter(value, true));

                return this;
            }

            otherParameters.put(key, new Parameter(value, false));

            return this;
        }

        /**
         * Adds a required to the builder.
         *
         * @param key The key.
         * @param value The value.
         *
         * @return the builder with the parameter.
         */

        public Builder requiredParameter(String key, String value) {
            if (otherParameters == null) {
                otherParameters = new HashMap<String, Parameter>();
            }

            otherParameters.put(key, new Parameter(value, true));

            return this;
        }

        /**
         * Builds a Bitcoin payment URI.
         *
         * @return a Bitcoin payment URI.
         */

        public BitcoinPaymentURI build() {
            return new BitcoinPaymentURI(this);
        }

    }

}