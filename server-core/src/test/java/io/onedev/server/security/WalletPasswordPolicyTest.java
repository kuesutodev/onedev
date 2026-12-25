package io.onedev.server.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.concurrent.Callable;

import org.apache.shiro.authc.AuthenticationException;
import org.apache.shiro.authc.UsernamePasswordToken;
import org.apache.shiro.authc.credential.DefaultPasswordService;
import org.apache.shiro.authz.UnauthenticatedException;
import org.apache.shiro.cache.MemoryConstrainedCacheManager;
import org.junit.jupiter.api.Test;

import io.onedev.server.OneDev;
import io.onedev.server.crypto.CryptoService;
import io.onedev.server.model.SsoProvider;
import io.onedev.server.model.User;
import io.onedev.server.model.support.administration.SecuritySetting;
import io.onedev.server.model.support.administration.sso.SsoAuthenticated;
import io.onedev.server.model.support.administration.sso.SsoConnector;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.SsoProviderService;
import io.onedev.server.service.UserService;
import io.onedev.server.web.page.security.PasswordResetPage;
import io.onedev.server.web.page.security.SignUpPage;

class WalletPasswordPolicyTest {
	@Test
	void rejectsPasswordAuthenticationIncludingCachedCredentialsAndAllowsRecovery() throws Exception {
		try (var oneDev = mockStatic(OneDev.class)) {
			var providers = mock(SsoProviderService.class);
			oneDev.when(() -> OneDev.getInstance(SsoProviderService.class)).thenReturn(providers);
			var connector = new WalletConnector();
			var provider = new SsoProvider();
			provider.setConnector(connector);
			when(providers.query()).thenReturn(List.of(provider));
			var passwords = new DefaultPasswordService();
			var user = new User();
			user.setId(12L);
			user.setName("wallet-admin");
			user.setPassword(passwords.encryptPassword("fixture-password"));
			var users = mock(UserService.class);
			when(users.findByName("wallet-admin")).thenReturn(user);
			var transactions = mock(TransactionService.class);
			when(transactions.call(any())).thenAnswer(it -> ((Callable<?>) it.getArgument(0)).call());
			var realm = new DefaultAuthenticatingService(passwords);
			set(realm, "userService", users);
			set(realm, "transactionService", transactions);
			realm.setCacheManager(new MemoryConstrainedCacheManager());
			realm.setAuthenticationCachingEnabled(true);
			var token = new UsernamePasswordToken("wallet-admin", "fixture-password");
			assertSame(user, realm.getAuthenticationInfo(token));
			connector.disabled = true;
			assertThrows(AuthenticationException.class, () -> realm.getAuthenticationInfo(token));
			realm.setAuthenticationCachingEnabled(false);
			assertThrows(AuthenticationException.class, () -> realm.getAuthenticationInfo(token));
			connector.enablePasswordAuthentication();
			assertSame(user, realm.getAuthenticationInfo(token));
			assertThrows(AuthenticationException.class,
					() -> realm.getAuthenticationInfo(new UsernamePasswordToken("wallet-admin", "wrong")));
			when(providers.query()).thenThrow(new IllegalStateException("storage unavailable"));
			assertThrows(IllegalStateException.class, () -> realm.getAuthenticationInfo(token));
		}
	}

	@Test
	void rejectsRememberedPasswordCookiesAndSelfSignUpWhenPasswordLoginDisabled() throws Exception {
		try (var oneDev = mockStatic(OneDev.class)) {
			var providers = mock(SsoProviderService.class);
			var settings = mock(SettingService.class);
			var users = mock(UserService.class);
			var crypto = mock(CryptoService.class);
			var securitySetting = new SecuritySetting();
			securitySetting.setEnableSelfRegister(true);

			oneDev.when(() -> OneDev.getInstance(SsoProviderService.class)).thenReturn(providers);
			oneDev.when(() -> OneDev.getInstance(SettingService.class)).thenReturn(settings);
			oneDev.when(() -> OneDev.getInstance(UserService.class)).thenReturn(users);
			when(settings.getSecuritySetting()).thenReturn(securitySetting);
			when(crypto.getCipherKey()).thenReturn(new byte[32]);

			var connector = new WalletConnector();
			var provider = new SsoProvider();
			provider.setConnector(connector);
			when(providers.query()).thenReturn(List.of(provider));

			var user = new User();
			user.setId(12L);
			user.setName("wallet-admin");
			when(users.get(12L)).thenReturn(user);

			var rememberMe = new TestRememberMeManager();
			setField(DefaultRememberMeManager.class, rememberMe, "cryptoService", crypto);
			setField(DefaultRememberMeManager.class, rememberMe, "settingService", settings);

			byte[] cookieBytes = rememberMe.toCookieBytes(user);
			assertEquals(user.getPrincipals(), rememberMe.fromCookieBytes(cookieBytes));
			assertDoesNotThrow(() -> SignUpPage.ensureSignUpAllowed(securitySetting));
			assertDoesNotThrow(() -> PasswordResetPage.ensurePasswordResetAllowed(securitySetting));

			// Wallet SSO password-disable policy rejects remembered cookies, self sign-up, and password reset
			connector.disabled = true;
			assertNull(rememberMe.fromCookieBytes(cookieBytes));
			assertThrows(UnauthenticatedException.class,
					() -> SignUpPage.ensureSignUpAllowed(securitySetting));
			assertThrows(UnauthenticatedException.class,
					() -> PasswordResetPage.ensurePasswordResetAllowed(securitySetting));

			// Re-enabling wallet password login while global disableInternalLogin is set still blocks all three
			connector.enablePasswordAuthentication();
			securitySetting.setDisableInternalLogin(true);
			assertNull(rememberMe.fromCookieBytes(cookieBytes));
			assertThrows(UnauthenticatedException.class,
					() -> SignUpPage.ensureSignUpAllowed(securitySetting));
			assertThrows(UnauthenticatedException.class,
					() -> PasswordResetPage.ensurePasswordResetAllowed(securitySetting));

			// Clearing disableInternalLogin restores all three
			securitySetting.setDisableInternalLogin(false);
			assertEquals(user.getPrincipals(), rememberMe.fromCookieBytes(cookieBytes));
			assertDoesNotThrow(() -> SignUpPage.ensureSignUpAllowed(securitySetting));
			assertDoesNotThrow(() -> PasswordResetPage.ensurePasswordResetAllowed(securitySetting));
		}
	}

	private static void set(Object target, String name, Object value) throws Exception {
		setField(DefaultAuthenticatingService.class, target, name, value);
	}

	private static void setField(Class<?> type, Object target, String name, Object value) throws Exception {
		var field = type.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	private static class TestRememberMeManager extends DefaultRememberMeManager {
		byte[] toCookieBytes(User user) {
			return convertPrincipalsToBytes(user.getPrincipals());
		}

		org.apache.shiro.subject.PrincipalCollection fromCookieBytes(byte[] bytes) {
			return convertBytesToPrincipals(bytes, null);
		}
	}

	private static class WalletConnector extends SsoConnector {
		private boolean disabled;
		@Override public boolean isWalletConnector() { return true; }
		@Override public boolean isPasswordAuthenticationDisabled() { return disabled; }
		@Override public void enablePasswordAuthentication() { disabled = false; }
		@Override public String getButtonImageUrl() { return "wallet.svg"; }
		@Override public String buildAuthUrl(String provider) { throw new UnsupportedOperationException(); }
		@Override public SsoAuthenticated handleAuthResponse(String provider) { throw new UnsupportedOperationException(); }
	}
}
