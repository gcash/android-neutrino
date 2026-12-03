package cash.bchd.android_neutrino.wallet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.Locale;
import java.util.Random;

public class PaymentLinkTest {

    // CHIP-2023-05-PayPro's test vectors' addresses and category.
    private static final String V0 = "qr7fzmep8g7h7ymfxy74lgc0v950j3r2959lhtxxsl";
    private static final String V2 = "zr7fzmep8g7h7ymfxy74lgc0v950j3r295z4y4gq0v";
    private static final String CATEGORY = "0afd5f9ad130d043f627fad3b422ab17cfb5ff0fc69e4782eea7bd0853948428";
    private static final long NOW = 1_800_000_000L;

    private static PaymentLink parse(String text) {
        try {
            return PaymentLink.parse(text, NOW);
        } catch (PaymentLink.ParseException e) {
            throw new AssertionError(text + ": " + e.getMessage(), e);
        }
    }

    private static void refused(String text, PaymentLink.Problem problem) {
        try {
            PaymentLink.parse(text, NOW);
            fail(text + " parsed; want " + problem);
        } catch (PaymentLink.ParseException e) {
            assertEquals(text, problem, e.problem);
        }
    }

    @Test
    public void readsTheChipsVectors() {
        PaymentLink plain = parse("bitcoincash:" + V0);
        assertEquals("bitcoincash:", plain.scheme);
        assertEquals(V0, plain.address);
        assertNull(plain.satoshis);
        assertFalse(plain.requestsTokens());

        assertEquals(V0, parse("bitcoincash:" + V0 + "?t").address);
        assertEquals("test", parse("bitcoincash:" + V0 + "?t&message=test").message);
        assertEquals("Tip for Alice at Venue",
                parse("bitcoincash:" + V0 + "?t&m=%54ip%20for%20%41lice%20at%20%56enue").message);
        PaymentLink expiring = parse("bitcoincash:" + V0 + "?t&e=1900000000&m=%54ip");
        assertEquals(Long.valueOf(1_900_000_000L), expiring.expires);
        assertEquals(Long.valueOf(123456), parse("bitcoincash:" + V2 + "?s=123456").satoshis);

        PaymentLink protocol = parse("bitcoincash:?r=example.com/pay/1234");
        assertEquals("", protocol.address);
        assertEquals("example.com/pay/1234", protocol.r);
        assertEquals(Long.valueOf(123400),
                parse("bitcoincash:" + V0 + "?amount=.001234&r=example.com/pay/1234").satoshis);
        assertEquals("Test at ACME (10% Friends & Family Discount)",
                parse("bitcoincash:" + V0 + "?amount=1&message=%54est%20at%20%41%43%4D%45%20%2810%25%20%46riends%20%26%20%46amily%20%44iscount%29").message);
        PaymentLink multi = parse("bitcoincash:" + V0 + "?s=12345&m=%4Dulti%0A%4Cine%0A%4Dessage%3A%20%54%CD%80%CC%B6est");
        assertEquals(Long.valueOf(12345), multi.satoshis);
        assertEquals("Multi\nLine\nMessage: T̶̀est", multi.message);

        PaymentLink tokens = parse("bitcoincash:" + V2 + "?c=" + CATEGORY + "&f=10000");
        assertTrue(tokens.requestsTokens());
        assertEquals(CATEGORY, tokens.category);
        assertEquals(Long.valueOf(10000), tokens.fungible);
        assertNull(tokens.commitment);
    }

    @Test
    public void readsTheUppercaseForm() {
        String[][] pairs = {
                {"bitcoincash:" + V0, "BITCOINCASH:" + V0.toUpperCase(Locale.ROOT)},
                {"bitcoincash:?r=example.com/pay/1234", "BITCOINCASH::R-EXAMPLE.COM/PAY/1234"},
                {"bitcoincash:" + V2 + "?c=" + CATEGORY + "&f=10000",
                        "BITCOINCASH:" + V2.toUpperCase(Locale.ROOT) + ":C-" + CATEGORY.toUpperCase(Locale.ROOT) + "+F-10000"},
                {"bitcoincash:" + V0 + "?s=1000&m=%54est%20at%20%41%43%4D%45%20%2810%25%20%46riends%20%26%20%46amily%20%44iscount%29",
                        "BITCOINCASH:" + V0.toUpperCase(Locale.ROOT) + ":S-1000+M-%54EST AT %41%43%4D%45 %2810%25 %46RIENDS %26 %46AMILY %44ISCOUNT%29"},
        };
        for (String[] pair : pairs) {
            PaymentLink usual = parse(pair[0]);
            PaymentLink upper = parse(pair[1]);
            assertEquals(pair[1], usual.scheme, upper.scheme);
            assertEquals(pair[1], usual.address, upper.address.toLowerCase(Locale.ROOT));
            assertEquals(pair[1], usual.satoshis, upper.satoshis);
            assertEquals(pair[1], usual.message, upper.message);
            assertEquals(pair[1], usual.r, upper.r);
            assertEquals(pair[1], usual.category, upper.category);
            assertEquals(pair[1], usual.fungible, upper.fungible);
        }
        // A "-" in a message, which the uppercase form leaves as it is, stays in it.
        assertEquals("a-b", parse("BITCOINCASH:" + V0.toUpperCase(Locale.ROOT) + ":M-A-B").message);
    }

    @Test
    public void refusesBtcLinks() {
        // A BTC invoice's legacy address is a BCH one too, and its amount is BTC, so paying it
        // would send BCH that the merchant never credits.
        String[] links = {
                "bitcoin:" + V0,
                "bitcoin:1BoatSLRHtKNngkdXEeobR76b53LETtpyT?amount=0.01",
                "BITCOIN:1BoatSLRHtKNngkdXEeobR76b53LETtpyT?amount=0.01",
                "bitcoin:?r=https://example.com/i/1234",
                "BITCOIN::R-EXAMPLE.COM/PAY/1234",
        };
        for (String link : links) {
            assertTrue(link, PaymentLink.isLink(link));
            refused(link, PaymentLink.Problem.BTC_LINK);
        }
    }

    @Test
    public void readsWhatTheWalletsWrite() {
        // Cashonize's buildPaymentRequestUri: amount= for BCH, then c, f and message.
        PaymentLink cashonize = parse("bitcoincash:" + V2 + "?amount=0.0005&c=" + CATEGORY + "&f=250&message=rent%20for%20May");
        assertEquals(Long.valueOf(50000), cashonize.satoshis);
        assertEquals(CATEGORY, cashonize.category);
        assertEquals(Long.valueOf(250), cashonize.fungible);
        assertEquals("rent for May", cashonize.message);
        // Older requests, which Cashonize still reads, write ft.
        assertEquals(Long.valueOf(7), parse("bitcoincash:" + V2 + "?c=" + CATEGORY + "&ft=7").fungible);

        // Paytaca's receive screen: c, then f.
        PaymentLink paytaca = parse("bitcoincash:" + V2 + "?c=" + CATEGORY + "&f=1500");
        assertEquals(Long.valueOf(1500), paytaca.fungible);
        assertNull(paytaca.satoshis);

        // Selene's buildReceiveRequest with legacy BIP 21, its default, and in its uppercase form,
        // with an NFT's commitment.
        PaymentLink selene = parse("bitcoincash:" + V2 + "?amount=0.00001&c=" + CATEGORY + "&n=ef&message=hi%20there");
        assertEquals(Long.valueOf(1000), selene.satoshis);
        assertEquals("ef", selene.commitment);
        PaymentLink seleneUpper = parse("BITCOINCASH:" + V2.toUpperCase(Locale.ROOT) + ":S-1000+C-"
                + CATEGORY.toUpperCase(Locale.ROOT) + "+N-EF+M-%48I THERE");
        assertEquals(Long.valueOf(1000), seleneUpper.satoshis);
        assertEquals(CATEGORY, seleneUpper.category);
        assertEquals("ef", seleneUpper.commitment);
        assertEquals("Hi there", seleneUpper.message);
    }

    @Test
    public void readsEmptyCommitmentsAndNoAmount() {
        assertEquals("", parse("bitcoincash:" + V2 + "?c=" + CATEGORY + "&n").commitment);
        assertEquals("", parse("bitcoincash:" + V2 + "?c=" + CATEGORY + "&n=").commitment);
        // f=0, or c alone, asks for the token with no amount, as Cashonize and Paytaca read it.
        assertNull(parse("bitcoincash:" + V2 + "?c=" + CATEGORY + "&f=0").fungible);
        PaymentLink categoryOnly = parse("bitcoincash:" + V2 + "?c=" + CATEGORY.toUpperCase(Locale.ROOT));
        assertTrue(categoryOnly.requestsTokens());
        assertEquals(CATEGORY, categoryOnly.category);
        assertEquals(Long.valueOf(PaymentLink.MAX_FUNGIBLE_AMOUNT),
                parse("bitcoincash:" + V2 + "?c=" + CATEGORY + "&f=9223372036854775807").fungible);
    }

    @Test
    public void refusesWhatItCantPayAsAsked() {
        String base = "bitcoincash:" + V2 + "?";
        String c = "c=" + CATEGORY;
        refused(base + "amount=1&amount=2", PaymentLink.Problem.REPEATED_PARAMETER);
        refused(base + c + "&f=1&ft=2", PaymentLink.Problem.REPEATED_PARAMETER);
        refused(base + c + "&C=" + CATEGORY, PaymentLink.Problem.REPEATED_PARAMETER);
        refused(base + "s=100&amount=0.000001", PaymentLink.Problem.CONFLICTING_AMOUNTS);
        refused(base + "m=a&message=b", PaymentLink.Problem.CONFLICTING_MESSAGES);
        for (String amount : new String[]{"abc", "1.123456789", "-1", "1e3", "", ".", "21000000.00000001"}) {
            refused(base + "amount=" + amount, PaymentLink.Problem.INVALID_AMOUNT);
        }
        for (String s : new String[]{"1.5", "-1", "abc", "", "2100000000000001"}) {
            refused(base + "s=" + s, PaymentLink.Problem.INVALID_AMOUNT);
        }
        refused(base + "c=ca7e", PaymentLink.Problem.INVALID_CATEGORY);
        refused(base + "c=" + CATEGORY.replace('a', 'g'), PaymentLink.Problem.INVALID_CATEGORY);
        for (String f : new String[]{"1.5", "-1", "abc", "", "9223372036854775808", "99999999999999999999"}) {
            refused(base + c + "&f=" + f, PaymentLink.Problem.INVALID_FUNGIBLE_AMOUNT);
        }
        refused(base + c + "&n=abc", PaymentLink.Problem.INVALID_COMMITMENT);
        refused(base + c + "&n=zz", PaymentLink.Problem.INVALID_COMMITMENT);
        refused(base + "f=1", PaymentLink.Problem.TOKENS_WITHOUT_CATEGORY);
        refused(base + "n=01", PaymentLink.Problem.TOKENS_WITHOUT_CATEGORY);
        refused(base + "e=soon", PaymentLink.Problem.INVALID_EXPIRATION);
        refused(base + "e=" + NOW, PaymentLink.Problem.EXPIRED);
        refused(base + "e=1", PaymentLink.Problem.EXPIRED);
        try {
            PaymentLink.parse(base + "amount=1&req-zeta=1&req-alpha=2", NOW);
            fail("a link requiring parameters parsed");
        } catch (PaymentLink.ParseException e) {
            assertEquals(PaymentLink.Problem.REQUIRED_PARAMETER, e.problem);
            assertEquals("alpha", e.parameter);
        }
    }

    @Test
    public void keepsEncodedSeparatorsInValues() {
        // The old parser decoded the whole link first, so an encoded "&" split a message.
        PaymentLink link = parse("bitcoincash:" + V0 + "?message=fish%26chips%3Dgood&label=A%20Shop&amount=1");
        assertEquals("fish&chips=good", link.message);
        assertEquals("A Shop", link.label);
        assertEquals(Long.valueOf(100_000_000L), link.satoshis);
        // A "+" is a space, as forms write links, and a "%" that begins no escape stays.
        assertEquals("a b 100%", parse("bitcoincash:" + V0 + "?message=a+b+100%").message);
        assertEquals("café", parse("bitcoincash:" + V0 + "?message=caf%C3%A9").message);
        // Unknown parameters are ignored.
        assertEquals(Long.valueOf(1), parse("bitcoincash:" + V0 + "?s=1&extra=1&t").satoshis);
    }

    @Test
    public void readsLinksInCapitalsInAnyLanguage() {
        // As QR codes often write them, also in Turkish, where a capital I lowercases to a dotless i.
        String address = V0.toUpperCase(Locale.ROOT);
        for (String language : new String[]{"en-US", "tr-TR"}) {
            InLocale.run(language, () -> {
                PaymentLink link = parse("BITCOINCASH:" + address + "?amount=0.5&LABEL=SHOP");
                assertNotNull(language, link);
                assertEquals(language, Long.valueOf(50_000_000L), link.satoshis);
                assertEquals(language, "SHOP", link.label);
                assertEquals(language, "bitcoincash:", link.scheme);
            });
        }
    }

    @Test
    public void tellsLinksWithParameters() {
        // As pasted whole, in either form, where an address typed in has none.
        assertTrue(PaymentLink.hasParameters("bitcoincash:" + V2 + "?c=" + CATEGORY));
        assertTrue(PaymentLink.hasParameters("BITCOINCASH:" + V2.toUpperCase(Locale.ROOT) + ":C-"
                + CATEGORY.toUpperCase(Locale.ROOT) + "+F-10"));
        assertFalse(PaymentLink.hasParameters("bitcoincash:" + V2));
        assertFalse(PaymentLink.hasParameters("BITCOINCASH:" + V2.toUpperCase(Locale.ROOT)));
        assertFalse(PaymentLink.hasParameters(V2 + "?c=" + CATEGORY));
        assertFalse(PaymentLink.hasParameters(null));
    }

    @Test
    public void writesTheAddressAsAFieldShowsIt() {
        assertEquals("bitcoincash:" + V0, parse("bitcoincash:" + V0 + "?amount=1").fullAddress());
        assertEquals("bchtest:" + V2, parse("bchtest:" + V2 + "?s=1000").fullAddress());
        // In capitals, as QR codes write them, the scheme is lowercased and the address kept.
        assertEquals("bitcoincash:" + V0.toUpperCase(Locale.ROOT),
                parse("BITCOINCASH:" + V0.toUpperCase(Locale.ROOT) + "?amount=1").fullAddress());
        // A legacy address has no prefix, and a link with only r has no address.
        assertEquals("1BoatSLRHtKNngkdXEeobR76b53LETtpyT",
                parse("bitcoincash:1BoatSLRHtKNngkdXEeobR76b53LETtpyT").fullAddress());
        assertEquals("", parse("bitcoincash:?r=example.com/pay/1").fullAddress());
    }

    @Test
    public void takesOtherTextForAddresses() {
        assertNull(parse(V0));
        assertNull(parse(""));
        assertNull(parse(null));
        assertNull(parse("https://example.com/?amount=1"));
        assertFalse(PaymentLink.isLink(V0));
        assertTrue(PaymentLink.isLink("BCHTEST:" + V0));
        assertEquals("bchtest:", parse("bchtest:" + V0 + "?amount=1").scheme);
    }

    @Test
    public void neverFailsOtherwiseOnAnyText() {
        // Whatever a QR code or a pasted link holds, the parser reads it, refuses it, or takes it
        // for no link, and nothing else.
        Random random = new Random(42);
        String alphabet = "bitcoinash:BCHTEST?&=%+-.0123456789abcdefABCDEF cfnmsreqt-zq";
        for (int i = 0; i < 20000; i++) {
            StringBuilder text = new StringBuilder(random.nextBoolean() ? "bitcoincash:" : "");
            int length = random.nextInt(60);
            for (int j = 0; j < length; j++) {
                text.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            try {
                PaymentLink.parse(text.toString(), NOW);
            } catch (PaymentLink.ParseException e) {
                assertNotNull(e.problem);
            }
        }
    }
}
