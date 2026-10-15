package io.onedev.server.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.concurrent.Callable;

import org.apache.shiro.authc.AuthenticationException;
import org.apache.shiro.authc.UsernamePasswordToken;
import org.apache.shiro.authc.credential.DefaultPasswordService;
import org.apache.shiro.cache.MemoryConstrainedCacheManager;
import org.junit.jupiter.api.Test;

import io.onedev.server.OneDev;
import io.onedev.server.model.SsoProvider;
import io.onedev.server.model.User;
import io.onedev.server.model.support.administration.sso.SsoAuthenticated;
import io.onedev.server.model.support.administration.sso.SsoConnector;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.service.SsoProviderService;
import io.onedev.server.service.UserService;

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

	private static void set(Object target, String name, Object value) throws Exception {
		var field = DefaultAuthenticatingService.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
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
