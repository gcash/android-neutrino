package cash.bchd.android_neutrino;

import android.content.Context;
import android.view.View;

import com.google.android.material.snackbar.Snackbar;

import cash.bchd.android_neutrino.wallet.Network;
import cash.bchd.android_neutrino.wallet.PaymentLink;

/**
 * PaymentLinks reads the payment links the app is handed, as a QR code, an NFC tag, a tapped link
 * or the clipboard has them, and refuses those the wallet can't pay as they ask, saying why: a BTC
 * one, one for another network, one written wrongly, one that has expired, one that requires a
 * parameter the wallet doesn't understand, which BIP 21 has refused, one that asks for tokens
 * where the screen sends BCH, and one that asks for tokens through a payment request, which the
 * wallet can't pay yet. Paying such a link with the BCH it names would pay something else.
 */
final class PaymentLinks {

    private PaymentLinks() {
    }

    /** Read is what reading some text found: a link to pay, none, or a link it refused. */
    static final class Read {
        /** The link, or null for text that isn't one, which is taken for an address. */
        final PaymentLink link;
        /** Whether the text is a link the wallet can't pay as it asks, which it said why of. */
        final boolean refused;

        private Read(PaymentLink link, boolean refused) {
            this.link = link;
            this.refused = refused;
        }
    }

    /**
     * Check is what reading text found, before anything is shown: the link to pay, none for text
     * that isn't one, or why the wallet can't pay it, as a string's ID, with the link's network or
     * the parameter it requires for the string to name.
     */
    static final class Check {
        final PaymentLink link;
        final int refused;
        final Network linkNetwork;
        final String parameter;

        private Check(PaymentLink link, int refused, Network linkNetwork, String parameter) {
            this.link = link;
            this.refused = refused;
            this.linkNetwork = linkNetwork;
            this.parameter = parameter;
        }
    }

    /**
     * check reads text as a payment link for the wallet on network at nowSeconds, since 1970, and
     * says whether it can pay it. A link that asks for tokens is refused unless tokens, where the
     * screen can send them.
     */
    static Check check(String text, Network network, boolean tokens, long nowSeconds) {
        Network linkNetwork = Network.ofUri(text);
        if (linkNetwork != null && linkNetwork != network) {
            return new Check(null, R.string.payment_link_other_network, linkNetwork, null);
        }
        PaymentLink link;
        try {
            link = PaymentLink.parse(text, nowSeconds);
        } catch (PaymentLink.ParseException e) {
            return new Check(null, reason(e), null, e.parameter);
        }
        if (link != null && link.requestsTokens()) {
            if (!tokens) {
                return new Check(null, R.string.payment_link_tokens, null, null);
            }
            if (link.r != null) {
                return new Check(null, R.string.payment_link_token_request, null, null);
            }
        }
        return new Check(link, 0, null, null);
    }

    /**
     * read reads text as a payment link for the wallet on network, showing on layout why it can't
     * pay it, if it can't. A link that asks for tokens is refused unless tokens, where the screen
     * can send them.
     */
    static Read read(View layout, String text, Network network, boolean tokens) {
        Check check = check(text, network, tokens, System.currentTimeMillis() / 1000);
        if (check.refused == 0) {
            return new Read(check.link, false);
        }
        Context context = layout.getContext();
        String message;
        if (check.linkNetwork != null) {
            message = context.getString(check.refused, Networks.name(context, check.linkNetwork),
                    Networks.name(context, network));
        } else if (check.parameter != null) {
            message = context.getString(check.refused, check.parameter);
        } else {
            message = context.getString(check.refused);
        }
        return refuse(layout, message);
    }

    // reason says why a link can't be paid as it asks.
    static int reason(PaymentLink.ParseException e) {
        switch (e.problem) {
            case BTC_LINK:
                return R.string.payment_link_btc;
            case EXPIRED:
                return R.string.payment_link_expired;
            case REQUIRED_PARAMETER:
                return R.string.payment_link_required_parameter;
            default:
                return R.string.payment_link_malformed;
        }
    }

    private static Read refuse(View layout, String reason) {
        Snackbar snackbar = Snackbar.make(layout, reason, Snackbar.LENGTH_LONG);
        snackbar.setTextMaxLines(5);
        snackbar.show();
        return new Read(null, true);
    }
}
