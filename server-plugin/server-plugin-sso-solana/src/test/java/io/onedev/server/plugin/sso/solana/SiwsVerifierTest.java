package io.onedev.server.plugin.sso.solana;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;
import org.junit.jupiter.api.Test;

class SiwsVerifierTest {

	@Test
	void authenticatesWalletBytesAcrossFormTransportAndRejectsTampering() {
		var key = new Ed25519PrivateKeyParameters(new byte[32], 0);
		var address = SiwsVerifier.encodeBase58(key.generatePublicKey().getEncoded());
		var message = "git.example wants you to sign in with your Solana account:\n" + address
				+ "\n\nSign in to GSG\n\nURI: https://git.example\nVersion: 1\nChain ID: mainnet\n"
				+ "Nonce: nonce123\nIssued At: 2026-10-15T10:00:00.123Z";
		var bytes = message.getBytes(StandardCharsets.UTF_8);
		var signer = new Ed25519Signer();
		signer.init(true, key);
		signer.update(bytes, 0, bytes.length);
		var signature = SiwsVerifier.encodeBase58(signer.generateSignature());
		assertTrue(SiwsVerifier.verify(message, signature, address));
		assertTrue(SiwsVerifier.verify(message.replace("\n", "\r\n"), signature, address));
		assertFalse(SiwsVerifier.verify(message.replace("nonce123", "nonce456"), signature, address));
		var otherSeed = new byte[32];
		otherSeed[0] = 1;
		var otherAddress = SiwsVerifier.encodeBase58(
				new Ed25519PrivateKeyParameters(otherSeed, 0).generatePublicKey().getEncoded());
		assertFalse(SiwsVerifier.verify(message, signature, otherAddress));
		assertFalse(SiwsVerifier.verify(message, "invalid0", address));
	}
}
