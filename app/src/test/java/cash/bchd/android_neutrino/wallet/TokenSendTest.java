package cash.bchd.android_neutrino.wallet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.google.protobuf.ByteString;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import io.grpc.Metadata;
import io.grpc.Status;
import walletrpc.Api;

public class TokenSendTest {

    private static final String CATEGORY = "0afd5f9ad130d043f627fad3b422ab17cfb5ff0fc69e4782eea7bd0853948428";
    private static final String OTHER = "8473d94f604de351cdee3030f6c354d36b257861ad8e95bbc0a06fbab2a2f9cf";
    private static final String TO = "bchtest:zr7fzmep8g7h7ymfxy74lgc0v950j3r295z4y4gq0v";
    private static final String MINE = "bchtest:zqmine00000000000000000000000000000000000";

    private static Api.CreatedOutput out(String address, long satoshis, Api.TokenData token, boolean change) {
        Api.CreatedOutput.Builder b = Api.CreatedOutput.newBuilder()
                .setAddress(address).setAmount(satoshis).setChange(change);
        if (token != null) {
            b.setToken(token);
        }
        return b.build();
    }

    private static Api.TokenData fungible(String category, long amount) {
        return Api.TokenData.newBuilder().setCategory(category).setAmount(amount).build();
    }

    private static Api.TokenData nft(String category, String commitment, Api.TokenData.Capability capability, long amount) {
        return Api.TokenData.newBuilder().setCategory(category).setHasNft(true).setCapability(capability)
                .setCommitment(ByteString.copyFrom(com.google.common.io.BaseEncoding.base16().lowerCase().decode(commitment)))
                .setAmount(amount).build();
    }

    @Test
    public void readsAFungibleSend() throws Exception {
        List<Api.CreatedOutput> outputs = Arrays.asList(
                out(MINE, 5000, null, true),
                out(TO, 1000, fungible(CATEGORY, 250), false),
                out(MINE, 1000, fungible(CATEGORY, 750), true),
                out(MINE, 1000, nft(CATEGORY, "01", Api.TokenData.Capability.MINTING, 0), true),
                out(MINE, 1000, fungible(OTHER, 9), true));
        // The recipient written as the user may have, without its prefix and in capitals.
        TokenSend send = TokenSend.of(CATEGORY, "ZR7FZMEP8G7H7YMFXY74LGC0V950J3R295Z4Y4GQ0V", outputs, 452);
        assertFalse(send.sendsNfts());
        assertEquals(250, send.fungibleSent);
        assertEquals(1000, send.bchSent);
        assertEquals(452, send.fee);
        assertEquals(1452, send.total());
    }

    @Test
    public void readsAnNftSend() throws Exception {
        List<Api.CreatedOutput> outputs = Arrays.asList(
                out(TO, 1000, nft(CATEGORY, "", Api.TokenData.Capability.NONE, 0), false),
                out(TO, 1149, nft(CATEGORY, "ab", Api.TokenData.Capability.MINTING, 0), false),
                out(MINE, 1000, fungible(CATEGORY, 7), true),
                out(MINE, 1000, nft(CATEGORY, "02", Api.TokenData.Capability.NONE, 0), true));
        TokenSend send = TokenSend.of(CATEGORY, TO, outputs, 890);
        assertTrue(send.sendsNfts());
        assertEquals(2, send.nftsSent.size());
        assertEquals("", send.nftsSent.get(0).commitment);
        assertEquals("ab", send.nftsSent.get(1).commitment);
        assertEquals(TokenNft.Capability.MINTING, send.nftsSent.get(1).capability);
        assertEquals(2149, send.bchSent);
    }

    @Test
    public void tellsWhatTheNftsSentAre() throws Exception {
        List<Api.CreatedOutput> outputs = Arrays.asList(
                out(TO, 1000, nft(CATEGORY, "01", Api.TokenData.Capability.MINTING, 0), false),
                out(TO, 1000, nft(CATEGORY, "02", Api.TokenData.Capability.NONE, 0), false),
                out(TO, 1000, nft(CATEGORY, "02", Api.TokenData.Capability.NONE, 0), false),
                out(TO, 1000, nft(CATEGORY, "03", Api.TokenData.Capability.MUTABLE, 0), false));
        TokenSend send = TokenSend.of(CATEGORY, TO, outputs, 900);
        List<TokenNft> rows = send.nftRows();
        assertEquals(4, rows.size());
        assertEquals("03", rows.get(3).commitment);
        assertEquals(TokenNft.Capability.MUTABLE, rows.get(3).capability);
        // Told apart, as two have the same commitment.
        assertTrue(rows.get(1).index != rows.get(2).index);

        TokenNft minting = new TokenNft(TokenNft.Capability.MINTING, "01", "aa", 0, 1000);
        TokenNft two = new TokenNft(TokenNft.Capability.NONE, "02", "aa", 1, 1000);
        TokenNft twoAgain = new TokenNft(TokenNft.Capability.NONE, "02", "bb", 0, 1000);
        TokenNft mutable = new TokenNft(TokenNft.Capability.MUTABLE, "03", "aa", 2, 1000);
        assertTrue(send.sendsOnly(Arrays.asList(minting, two, twoAgain, mutable)));
        assertTrue(send.sendsOnly(Arrays.asList(mutable, twoAgain, two, minting,
                new TokenNft(TokenNft.Capability.NONE, "04", "cc", 0, 1000))));
        // One of a commitment picked can't cover two sent.
        assertFalse(send.sendsOnly(Arrays.asList(minting, two, mutable)));
        // The same commitment with another capability isn't the NFT picked.
        assertFalse(send.sendsOnly(Arrays.asList(minting, two, twoAgain,
                new TokenNft(TokenNft.Capability.NONE, "03", "aa", 2, 1000))));

        send.expect(true, Arrays.asList(minting, two, twoAgain, mutable));
        // As the confirmation screen has the picks, through an intent.
        send.expect(true, TokenSend.fromPicks(TokenSend.picks(Arrays.asList(minting, two, twoAgain, mutable))));
        expectRefused(send, true, TokenSend.fromPicks(TokenSend.picks(Arrays.asList(minting, two, mutable))));
        assertNull(TokenSend.fromPicks(null));
        send.expect(true, null);
        expectRefused(send, true, Arrays.asList(minting, two, mutable));
        expectRefused(send, false, null);
        TokenSend fungible = TokenSend.of(CATEGORY, TO, Arrays.asList(
                out(TO, 1000, fungible(CATEGORY, 5), false)), 400);
        fungible.expect(false, null);
        expectRefused(fungible, true, null);
    }

    private static void expectRefused(TokenSend send, boolean nfts, List<TokenNft> picked) {
        try {
            send.expect(nfts, picked);
            fail("expected " + (nfts ? "NFTs" : "a fungible amount") + " of " + picked);
        } catch (TokenSend.UnexpectedTransaction expected) {
        }
    }

    private static void refused(String why, List<Api.CreatedOutput> outputs) {
        try {
            TokenSend.of(CATEGORY, TO, outputs, 500);
            fail(why + ": read as a token send");
        } catch (TokenSend.UnexpectedTransaction expected) {
        }
    }

    @Test
    public void refusesWhatWasntAsked() {
        Api.TokenData sent = fungible(CATEGORY, 250);
        refused("an output to a stranger", Arrays.asList(
                out(TO, 1000, sent, false),
                out("bchtest:zqstranger000000000000000000000000000000000", 1000, sent, false)));
        refused("BCH alone to the recipient", Arrays.asList(
                out(TO, 1000, sent, false), out(TO, 5000, null, false)));
        refused("another token to the recipient", Arrays.asList(
                out(TO, 1000, sent, false), out(TO, 1000, fungible(OTHER, 1), false)));
        refused("nothing of the token sent", Arrays.asList(
                out(MINE, 1000, sent, true)));
        refused("an NFT and a fungible amount", Arrays.asList(
                out(TO, 1000, sent, false),
                out(TO, 1000, nft(CATEGORY, "01", Api.TokenData.Capability.NONE, 0), false)));
        refused("an NFT with a fungible amount", Arrays.asList(
                out(TO, 1000, nft(CATEGORY, "01", Api.TokenData.Capability.NONE, 5), false)));
    }

    @Test
    public void readsWhatAShortSendNeeds() {
        Metadata trailers = new Metadata();
        trailers.put(Metadata.Key.of("needed-satoshis", Metadata.ASCII_STRING_MARSHALLER), "1452");
        trailers.put(Metadata.Key.of("available-satoshis", Metadata.ASCII_STRING_MARSHALLER), "300");
        Throwable shortOfBch = Status.FAILED_PRECONDITION.withDescription("insufficient funds")
                .asRuntimeException(trailers);
        Wallet.FundsShort funds = Wallet.fundsShort(shortOfBch);
        assertEquals(1452, funds.needed);
        assertEquals(300, funds.available);
        assertFalse(Wallet.isTooLarge(shortOfBch));

        Metadata tooLargeTrailers = new Metadata();
        tooLargeTrailers.put(Metadata.Key.of("too-large", Metadata.ASCII_STRING_MARSHALLER), "true");
        Throwable tooLarge = Status.FAILED_PRECONDITION.withDescription("send fewer at once")
                .asRuntimeException(tooLargeTrailers);
        assertNull(Wallet.fundsShort(tooLarge));
        assertTrue(Wallet.isTooLarge(tooLarge));
        // A refused burn fails with the same code, and says nothing of its size.
        Throwable burn = Status.FAILED_PRECONDITION.withDescription("would burn tokens").asRuntimeException();
        assertFalse(Wallet.isTooLarge(burn));
        assertNull(Wallet.fundsShort(Status.UNKNOWN.asRuntimeException(trailers)));
        assertFalse(Wallet.isTooLarge(Status.UNAVAILABLE.asRuntimeException()));
    }

    @Test
    public void writesTxidsBackAsHashes() {
        String txid = "8473d94f604de351cdee3030f6c354d36b257861ad8e95bbc0a06fbab2a2f9cf";
        assertEquals(txid, Wallet.txidToString(ByteString.copyFrom(Wallet.txidToHash(txid))));
    }
}
