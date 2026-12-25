package io.onedev.server.web.page.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Map;
import java.util.concurrent.Callable;

import org.apache.shiro.mgt.DefaultSecurityManager;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.util.ThreadContext;
import org.apache.wicket.RestartResponseException;
import org.apache.wicket.Session;
import org.apache.wicket.mock.MockApplication;
import org.apache.wicket.request.Request;
import org.apache.wicket.request.Response;
import org.apache.wicket.request.flow.RedirectToUrlException;
import org.apache.wicket.session.HttpSessionStore;
import org.apache.wicket.util.tester.WicketTester;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import io.onedev.server.OneDev;
import io.onedev.server.model.EmailAddress;
import io.onedev.server.model.SsoAccount;
import io.onedev.server.model.SsoProvider;
import io.onedev.server.model.User;
import io.onedev.server.model.support.administration.sso.SsoAuthenticated;
import io.onedev.server.model.support.administration.sso.SsoConnector;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.EmailAddressService;
import io.onedev.server.service.SsoAccountService;
import io.onedev.server.service.SsoProviderService;
import io.onedev.server.service.UserService;
import io.onedev.server.web.WebSession;
import io.onedev.server.web.translation.TranslationStringResourceLoader;

/** Exercise the real callback's ownership decisions; mock only persistence/injection boundaries. */
class WalletIdentityResolutionTest {
	private WicketTester tester;
	private MockedStatic<OneDev> oneDev;
	private Subject previous;
	private Subject subject;
	private SsoAccountService accounts;
	private EmailAddressService emails;
	private UserService users;
	private SsoProvider provider;
	private User user;
	private TestConnector connector;

	@BeforeEach
	void setUp() {
		oneDev = mockStatic(OneDev.class);
		var server = mock(OneDev.class);
		when(server.isReady()).thenReturn(true);
		oneDev.when(OneDev::getInstance).thenReturn(server);
		accounts = mock(SsoAccountService.class);
		emails = mock(EmailAddressService.class);
		users = mock(UserService.class);
		var providers = mock(SsoProviderService.class);
		var transactions = mock(TransactionService.class);
		when(transactions.call(any())).thenAnswer(it -> ((Callable<?>) it.getArgument(0)).call());
		doAnswer(it -> { ((Runnable) it.getArgument(0)).run(); return null; }).when(transactions).run(any());
		oneDev.when(() -> OneDev.getInstance(SsoProviderService.class)).thenReturn(providers);
		oneDev.when(() -> OneDev.getInstance(UserService.class)).thenReturn(users);
		var services = Map.of("ssoAccountService", accounts, "emailAddressService", emails,
				"transactionService", transactions, "userService", users);
		tester = new WicketTester(new MockApplication() {
			@Override
			protected void init() {
				super.init();
				setSessionStoreProvider(HttpSessionStore::new);
			}

			@Override
			public Session newSession(Request request, Response response) {
				return new WebSession(request);
			}
		});
		tester.getApplication().getResourceSettings().getStringResourceLoaders()
				.add(0, new TranslationStringResourceLoader());
		tester.getApplication().getComponentInstantiationListeners().add(component -> {
			if (component instanceof SsoProcessPage) {
				services.forEach((name, value) -> {
					try {
						var field = SsoProcessPage.class.getDeclaredField(name);
						field.setAccessible(true);
						field.set(component, value);
					} catch (ReflectiveOperationException e) {
						throw new RuntimeException(e);
					}
				});
			}
		});
		previous = ThreadContext.getSubject();
		subject = new Subject.Builder(new DefaultSecurityManager())
				.principals(SecurityUtils.PRINCIPALS_ANONYMOUS).buildSubject();
		ThreadContext.bind(subject);
		connector = new TestConnector();
		provider = new SsoProvider();
		provider.setId(5L);
		provider.setName("wallet");
		provider.setConnector(connector);
		when(providers.find("wallet")).thenReturn(provider);
		user = new User();
		user.setId(12L);
		user.setName("owner");
		when(users.get(12L)).thenReturn(user);
		when(users.load(12L)).thenReturn(user);
		tester.getSession().bind();
		tester.getSession().setAttribute("redirectUrl", "/");
	}

	@AfterEach
	void tearDown() {
		tester.destroy();
		oneDev.close();
		ThreadContext.unbindSubject();
		if (previous != null)
			ThreadContext.bind(previous);
	}

	private void callback() {
		new SsoProcessPage(SsoProcessPage.paramsOf(SsoProcessPage.STAGE_CALLBACK, "wallet"));
	}

	@Test
	void unlinkedWalletCannotReclaimAccountThroughRetainedVerifiedEmail() {
		for (var email : new String[] {"address@gsg.local", "address@evm.local", "address@solana.local"}) {
			connector.email = email;
			var retained = new EmailAddress();
			retained.setValue(email);
			retained.setOwner(user);
			retained.setVerificationCode(null);
			when(emails.findByValue(email)).thenReturn(retained);
			assertThrows(RestartResponseException.class, this::callback);
			assertTrue(SecurityUtils.isAnonymous());
			verify(accounts, never()).create(any());
			verify(emails, never()).delete(any());
		}
	}

	@Test
	void existingWalletLinkAuthenticatesWithoutReconciliationAndExplicitRelinkWorks() {
		var account = new SsoAccount();
		account.setUser(user);
		account.setProvider(provider);
		account.setSubject("wallet-address");
		when(accounts.find(provider, "wallet-address")).thenReturn(account);
		assertThrows(RedirectToUrlException.class, this::callback);
		assertEquals(user, SecurityUtils.getAuthUser());
		verifyNoInteractions(emails);
		when(accounts.find(provider, "wallet-address")).thenReturn(null);
		tester.getSession().setAttribute(SsoProcessPage.SESSION_ATTR_LINK_MODE, user.getId());
		assertThrows(RestartResponseException.class, this::callback);
		verify(accounts).create(argThat(link -> link.getUser().equals(user)
				&& link.getSubject().equals("wallet-address")));
	}

	@Test
	void ordinaryProviderStillReconcilesVerifiedMailbox() {
		connector.wallet = false;
		connector.email = "person@example.org";
		var email = new EmailAddress();
		email.setOwner(user);
		email.setValue(connector.email);
		email.setVerificationCode(null);
		when(emails.findByValue(connector.email)).thenReturn(email);
		assertThrows(RedirectToUrlException.class, this::callback);
		assertEquals(user, SecurityUtils.getAuthUser());
		verify(accounts).create(any());
	}

	@Test
	void rotatesSessionOnDirectAnonymousSsoInitiationAndCallbackAndValidatesSocialHandles() {
		tester.getRequest().getSession().setAttribute("preAuthFixationMarker", "must-be-cleared");
		assertThrows(RedirectToUrlException.class,
				() -> new SsoProcessPage(SsoProcessPage.paramsOf(SsoProcessPage.STAGE_INITIATE, "wallet")));
		assertNull(tester.getRequest().getSession().getAttribute("preAuthFixationMarker"));

		String preCallbackSessionId = tester.getRequest().getSession().getId();
		var account = new SsoAccount();
		account.setUser(user);
		account.setProvider(provider);
		account.setSubject("wallet-address");
		when(accounts.find(provider, "wallet-address")).thenReturn(account);
		assertThrows(RedirectToUrlException.class, this::callback);
		assertNotEquals(preCallbackSessionId, tester.getRequest().getSession().getId());

		// Validate social profile patterns
		assertTrue("@wallet_dev".matches(User.TWITTER_HANDLE_PATTERN));
		assertFalse("evil/../../path".matches(User.TWITTER_HANDLE_PATTERN));
		assertTrue("wallet#1234".matches(User.DISCORD_NAME_PATTERN));
		assertTrue("123456789012345678".matches(User.DISCORD_SNOWFLAKE_PATTERN));
		assertFalse("wallet#1234".matches(User.DISCORD_SNOWFLAKE_PATTERN));
		assertFalse("evil?x=1".matches(User.DISCORD_NAME_PATTERN));
		assertTrue("wallet-dev".matches(User.GITHUB_USERNAME_PATTERN));
		assertFalse("-bad-handle-".matches(User.GITHUB_USERNAME_PATTERN));
		assertFalse("evil/path".matches(User.GITHUB_USERNAME_PATTERN));

		// Server-side omission of "Link Existing User" password tab for wallets or disabled password login
		assertFalse(SsoProcessPage.canLinkExistingUserWithPassword(provider, false, false));
		connector.wallet = false;
		assertTrue(SsoProcessPage.canLinkExistingUserWithPassword(provider, false, false));
		assertFalse(SsoProcessPage.canLinkExistingUserWithPassword(provider, true, false));
		assertFalse(SsoProcessPage.canLinkExistingUserWithPassword(provider, false, true));

		// Collision-free default login name suggestion
		when(users.findByName("0x7e5f_5bdf")).thenReturn(user);
		when(users.findByName("0x7e5f_5bdf2")).thenReturn(null);
		assertEquals("0x7e5f_5bdf2", SsoProcessPage.suggestAvailableUserName("0x7E5F_5Bdf", users));
	}

	private static class TestConnector extends SsoConnector {
		private String email = "address@gsg.local";
		private boolean wallet = true;
		@Override public boolean isWalletConnector() { return wallet; }
		@Override public String getButtonImageUrl() { return "wallet.svg"; }
		@Override public String buildAuthUrl(String name) { return "https://git.example/~evm-signin/" + name; }
		@Override public SsoAuthenticated handleAuthResponse(String name) {
			return new SsoAuthenticated("wallet-address", "wallet", email, null, null, null);
		}
	}
}
