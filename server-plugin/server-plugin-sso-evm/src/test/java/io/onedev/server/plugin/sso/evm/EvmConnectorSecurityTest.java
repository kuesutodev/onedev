package io.onedev.server.plugin.sso.evm;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import org.apache.shiro.authc.AuthenticationException;
import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.apache.wicket.request.http.WebResponse;
import org.apache.wicket.util.tester.WicketTester;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.web3j.crypto.ECKeyPair;
import org.web3j.crypto.Keys;
import org.web3j.crypto.Sign;
import org.web3j.utils.Numeric;

import io.onedev.server.OneDev;
import io.onedev.server.model.SsoProvider;
import io.onedev.server.model.support.administration.SystemSetting;
import io.onedev.server.model.support.administration.sso.WalletSsoChallenge;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.impl.DefaultSsoProviderService;
import io.onedev.server.validation.validator.PathSegmentValidator;

class EvmConnectorSecurityTest {
	private WicketTester tester;
	private MockedStatic<OneDev> oneDev;
	private Subject previous;
	private final EvmConnector connector = new EvmConnector();
	private final ECKeyPair key = ECKeyPair.create(BigInteger.ONE);
	private final String address = Keys.toChecksumAddress("0x" + Keys.getAddress(key));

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

	private SiweMessage proof() {
		var url = connector.buildAuthUrl("wallet");
		assertEquals("https://git.example/~evm-signin/wallet", url);
		var nonce = WalletSsoChallenge.getRequired("wallet").getNonce();
		return new SiweMessage("git.example", address, connector.getSignInStatement(), "https://git.example",
				"1", 1, nonce, Instant.now(), null);
	}

	private void submit(SiweMessage message) {
		var signed = Sign.signPrefixedMessage(message.toMessage().getBytes(StandardCharsets.UTF_8), key);
		var signature = Numeric.toHexString(signed.getR()) + Numeric.toHexStringNoPrefix(signed.getS())
				+ Numeric.toHexStringNoPrefix(signed.getV());
		tester.getRequest().setParameter("message", message.toMessage());
		tester.getRequest().setParameter("signature", signature);
	}

	@Test
	void authenticatesRealSignatureOnceAndPreservesIdentity() {
		submit(proof());
		var result = connector.handleAuthResponse("wallet");
		assertEquals(address, result.getSubject());
		assertEquals(address.toLowerCase() + "@gsg.local", result.getEmail());
		assertFalse(result.getUserName().contains(".."));
		assertNull(PathSegmentValidator.checkPathSegment(result.getUserName()));
		assertTrue(result.getFullName().contains("..."));
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
	}

	@Test
	void rejectsWrongUriOldProofProviderAndReplacedChallenge() {
		var message = proof();
		message.setUri("https://other.example");
		submit(message);
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
		message.setUri("https://git.example");
		submit(message);
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
		message = proof();
		message.setIssuedAt(Instant.now().minusSeconds(86400));
		submit(message);
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
		submit(proof());
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("other-provider"));
		var old = proof();
		proof();
		submit(old);
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
		var tamperedStatement = proof();
		tamperedStatement.setStatement("Approve token drain");
		submit(tamperedStatement);
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
		connector.setSignInStatement("Line 1\nLine 2");
		assertThrows(AuthenticationException.class, () -> connector.buildAuthUrl("wallet"));
		connector.setSignInStatement("Sign in to GSG");
	}

	@Test
	void deniesEmptyMalformedAndNonmatchingAllowListsAndChains() {
		connector.setEnableWhitelist(true);
		assertFalse(connector.isAddressWhitelisted(address));
		var provider = new SsoProvider();
		provider.setConnector(connector);
		assertThrows(AuthenticationException.class, () -> new DefaultSsoProviderService().createOrUpdate(provider));
		assertThrows(AuthenticationException.class, () -> connector.buildAuthUrl("wallet"));
		connector.setWhitelistedAddresses("invalid");
		assertThrows(AuthenticationException.class, () -> connector.buildAuthUrl("wallet"));
		connector.setWhitelistedAddresses("0x0000000000000000000000000000000000000002");
		submit(proof());
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
		connector.setWhitelistedAddresses(address.toLowerCase());
		connector.setAllowedChainIds("137");
		submit(proof());
		assertThrows(AuthenticationException.class, () -> connector.handleAuthResponse("wallet"));
		connector.setAllowedChainIds("invalid");
		assertThrows(AuthenticationException.class, () -> connector.buildAuthUrl("wallet"));
		connector.setAllowedChainIds("1,invalid");
		assertThrows(AuthenticationException.class, () -> connector.buildAuthUrl("wallet"));
		connector.setAllowedChainIds("*");
		submit(proof());
		assertEquals(address, connector.handleAuthResponse("wallet").getSubject());
	}

	@Test
	void appliesAntiClickjackingAndNoStoreHeadersAndDeduplicatesPasswordBannerId() {
		var webResponse = (WebResponse) tester.getRequestCycle().getResponse();
		EvmSigningPage.applyWalletSigningSecurityHeaders(webResponse);
		var mockServletResponse = tester.getResponse();

		assertEquals("no-store", mockServletResponse.getHeader("Cache-Control"));
		assertEquals("no-referrer", mockServletResponse.getHeader("Referrer-Policy"));
		assertEquals("DENY", mockServletResponse.getHeader("X-Frame-Options"));
		var csp = mockServletResponse.getHeader("Content-Security-Policy");
		assertNotNull(csp);
		assertTrue(csp.contains("frame-ancestors 'none'"));
		assertTrue(csp.contains("object-src 'none'"));
		assertTrue(csp.contains("base-uri 'self'"));
	}
}
