package io.onedev.server.plugin.sso.solana;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.charset.StandardCharsets;
import java.time.Instant;

import org.apache.shiro.authc.AuthenticationException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.apache.wicket.request.http.WebResponse;
import org.apache.wicket.util.tester.WicketTester;
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters;
import org.bouncycastle.crypto.signers.Ed25519Signer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import io.onedev.server.OneDev;
import io.onedev.server.model.SsoProvider;
import io.onedev.server.model.support.administration.SystemSetting;
import io.onedev.server.model.support.administration.sso.WalletSsoChallenge;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.impl.DefaultSsoProviderService;
import io.onedev.server.validation.validator.PathSegmentValidator;

class SolanaConnectorSecurityTest {
	private WicketTester tester;
	private MockedStatic<OneDev> oneDev;
	private Subject previous;
	private final SolanaConnector connector = new SolanaConnector();
	private final Ed25519PrivateKeyParameters key = new Ed25519PrivateKeyParameters(new byte[32], 0);
	private final String address = SiwsVerifier.encodeBase58(key.generatePublicKey().getEncoded());

	@BeforeEach
	void setUp() {
		tester = new WicketTester();
		previous = ThreadContext.getSubject();
		ThreadContext.bind(new Subject.Builder(new DefaultSecurityManager())
				.principals(SecurityUtils.PRINCIPALS_ANONYMOUS).buildSubject());
		oneDev = mockStatic(OneDev.class);
		var settings = mock(SettingService.class);
		var system = new SystemSetting();
		system.setServerUrl("https://git.example");
		when(settings.getSystemSetting()).thenReturn(system);
		oneDev.when(() -> OneDev.getInstance(SettingService.class)).thenReturn(settings);
	}

	@AfterEach
	void tearDown() {
		oneDev.close();
		tester.destroy();
		ThreadContext.unbindSubject();
		if (previous != null)
			ThreadContext.bind(previous);
	}

	private String proof() {
		var url = connector.buildAuthUrl("wallet");
		assertEquals("https://git.example/~solana-signin/wallet", url);
		var nonce = WalletSsoChallenge.getRequired("wallet").getNonce();
		return "git.example wants you to sign in with your Solana account:\n" + address
				+ "\n\n" + connector.getSignInStatement() + "\n\nURI: https://git.example\nVersion: 1\nChain ID: mainnet\nNonce: "
				+ nonce + "\nIssued At: " + Instant.now();
	}

	private void submit(String message) {
		var bytes = message.getBytes(StandardCharsets.UTF_8);
		var signer = new Ed25519Signer();
		signer.init(true, key);
		signer.update(bytes, 0, bytes.length);
		tester.getRequest().setParameter("message", message);
		tester.getRequest().setParameter("signature", SiwsVerifier.encodeBase58(signer.generateSignature()));
		tester.getRequest().setParameter("address", address);
	}

	@Test
	void authenticatesRealSignatureOnceAndPreservesIdentity() {
		submit(proof());
		var result = connector.handleAuthResponse("wallet");
		assertEquals(address, result.getSubject());
		assertEquals(address + "@solana.local", result.getEmail());
		assertFalse(result.getUserName().contains(".."));
		assertNull(PathSegmentValidator.checkPathSegment(result.getUserName()));
		assertTrue(result.getFullName().contains("..."));
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
	}

	@Test
	void rejectsWrongUriOldProofProviderAndFailedCallbackReplay() {
		var message = proof();
		submit(message.replace("https://git.example", "https://other.example"));
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
		submit(message);
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
		message = proof().replaceAll("Issued At: .*", "Issued At: " + Instant.now().minusSeconds(86400));
		submit(message);
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
		submit(proof());
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("other-provider"));
		submit(proof().replace("Sign in to GSG", "Approve token drain"));
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
		connector.setSignInStatement("Line 1\nLine 2");
		assertThrows(AuthenticationException.class, () -> connector.buildAuthUrl("wallet"));
		connector.setSignInStatement("Sign in to GSG");
	}

	@Test
	void deniesInvalidConfigurationAndEnforcesAddressAndChain() {
		connector.setEnableWhitelist(true);
		assertFalse(connector.isAddressWhitelisted(address));
		var provider = new SsoProvider();
		provider.setConnector(connector);
		assertThrows(AuthenticationException.class, () -> new DefaultSsoProviderService().createOrUpdate(provider));
		assertThrows(AuthenticationException.class, () -> connector.buildAuthUrl("wallet"));
		connector.setWhitelistedAddresses("invalid");
		assertThrows(AuthenticationException.class, () -> connector.buildAuthUrl("wallet"));
		connector.setWhitelistedAddresses("11111111111111111111111111111111");
		submit(proof());
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
		connector.setWhitelistedAddresses(address);
		connector.setAllowedChainIds("devnet");
		submit(proof());
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
		connector.setAllowedChainIds("mainnet,invalid");
		assertThrows(AuthenticationException.class, () -> connector.buildAuthUrl("wallet"));
		connector.setAllowedChainIds("*");
		submit(proof());
		assertEquals(address, connector.handleAuthResponse("wallet").getSubject());
	}

	@Test
	void appliesAntiClickjackingAndNoStoreHeadersAndSupportsSolflareProviderShapes() throws Exception {
		var webResponse = (WebResponse) tester.getRequestCycle().getResponse();
		SolanaSigningPage.applyWalletSigningSecurityHeaders(webResponse);
		var mockServletResponse = tester.getResponse();

		assertEquals("no-store", mockServletResponse.getHeader("Cache-Control"));
		assertEquals("no-referrer", mockServletResponse.getHeader("Referrer-Policy"));
		assertEquals("DENY", mockServletResponse.getHeader("X-Frame-Options"));
		var csp = mockServletResponse.getHeader("Content-Security-Policy");
		assertNotNull(csp);
		assertTrue(csp.contains("frame-ancestors 'none'"));
		assertTrue(csp.contains("object-src 'none'"));
		assertTrue(csp.contains("base-uri 'self'"));

		try (var stream = SolanaSigningPage.class.getResourceAsStream("SolanaSigningPage.html")) {
			assertNotNull(stream);
			var markup = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
			assertTrue(markup.contains("window.solflare"));
			assertTrue(markup.contains("provider.publicKey"));
			assertTrue(markup.contains("signedMessage.signature"));
			assertFalse(markup.contains("unpkg.com"));
			assertFalse(markup.contains("bundle.run"));
		}
	}
}
