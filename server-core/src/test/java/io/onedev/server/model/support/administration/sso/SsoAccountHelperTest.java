package io.onedev.server.model.support.administration.sso;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.model.Group;
import io.onedev.server.model.Membership;
import io.onedev.server.model.SsoAccount;
import io.onedev.server.model.SsoProvider;
import io.onedev.server.model.User;
import io.onedev.server.service.impl.DefaultSsoProviderService;

class SsoAccountHelperTest {

	@Test
	void onlyExplicitLinkForTheCurrentAccountBypassesTheLoginRedirect() {
		var user = new User();
		user.setId(12L);
		assertTrue(SsoAccountHelper.isLinkRequest(user, 12L));
		assertFalse(SsoAccountHelper.isLinkRequest(user, null));
		assertFalse(SsoAccountHelper.isLinkRequest(user, 13L));
		assertFalse(SsoAccountHelper.isLinkRequest(null, 12L));
		user.setDisabled(true);
		assertFalse(SsoAccountHelper.isLinkRequest(user, 12L));
		user.setDisabled(false);
		user.setType(User.Type.SERVICE);
		assertFalse(SsoAccountHelper.isLinkRequest(user, 12L));
	}

	@Test
	void preventsAdminLockoutAcrossAllowlistChangesServiceSavesAndProviderDeletion() {
		var adminGroup = new Group();
		adminGroup.setId(10L);
		adminGroup.setAdministrator(true);

		var admin = new User();
		admin.setId(2L);
		admin.setName("admin");
		var membership = new Membership();
		membership.setUser(admin);
		membership.setGroup(adminGroup);
		admin.getMemberships().add(membership);

		var connector = new TestWalletConnector();
		connector.allowedSubjects = Set.of("0xAdminWallet");

		var provider = new SsoProvider();
		provider.setId(100L);
		provider.setName("evm");
		provider.setConnector(connector);

		var adminAccount = new SsoAccount();
		adminAccount.setId(200L);
		adminAccount.setUser(admin);
		adminAccount.setProvider(provider);
		adminAccount.setSubject("0xAdminWallet");
		admin.getSsoAccounts().add(adminAccount);
		provider.getAccounts().add(adminAccount);

		assertTrue(SsoAccountHelper.hasLinkedWallet(admin));
		assertTrue(SsoAccountHelper.wouldLeaveAdministratorWithoutWallet(admin, adminAccount));
		assertTrue(SsoAccountHelper.wouldLeaveAdministratorWithoutWallet(provider));
		assertThrows(ExplicitException.class, () -> new DefaultSsoProviderService().delete(provider));

		// Enabling password-disable succeeds when admin holds a whitelisted wallet
		connector.disablePassword = true;
		assertDoesNotThrow(() -> SsoAccountHelper.ensureAdminWalletAccessPreserved(
				provider, List.of(provider), admin, List.of(admin)));

		// Narrowing the whitelist to exclude the admin's wallet while password login is disabled fails
		var restrictedConnector = new TestWalletConnector();
		restrictedConnector.disablePassword = true;
		restrictedConnector.allowedSubjects = Set.of("0xOtherWallet");
		var updatedProvider = new SsoProvider();
		updatedProvider.setId(100L);
		updatedProvider.setName("evm");
		updatedProvider.setConnector(restrictedConnector);
		assertThrows(ExplicitException.class, () -> SsoAccountHelper.ensureAdminWalletAccessPreserved(
				updatedProvider, List.of(provider), admin, List.of(admin)));

		// Service save with disablePasswordLogin=true and no authenticated/admin wallet rejects lockout
		assertThrows(ExplicitException.class, () -> new DefaultSsoProviderService().createOrUpdate(updatedProvider));

		// Adding a second permitted wallet on another provider allows deleting the first provider
		var backupConnector = new TestWalletConnector();
		backupConnector.allowedSubjects = Set.of("SolanaAdminKey");
		var backupProvider = new SsoProvider();
		backupProvider.setId(101L);
		backupProvider.setName("solana");
		backupProvider.setConnector(backupConnector);
		var backupAccount = new SsoAccount();
		backupAccount.setId(201L);
		backupAccount.setUser(admin);
		backupAccount.setProvider(backupProvider);
		backupAccount.setSubject("SolanaAdminKey");
		admin.getSsoAccounts().add(backupAccount);
		backupProvider.getAccounts().add(backupAccount);

		assertFalse(SsoAccountHelper.wouldLeaveAdministratorWithoutWallet(provider));
	}

	private static class TestWalletConnector extends SsoConnector {
		private boolean disablePassword;
		private Set<String> allowedSubjects = Set.of();

		@Override
		public boolean isWalletConnector() {
			return true;
		}

		@Override
		public boolean isPasswordAuthenticationDisabled() {
			return disablePassword;
		}

		@Override
		public boolean isSubjectPermitted(String subject) {
			return allowedSubjects.isEmpty() || allowedSubjects.contains(subject);
		}

		@Override
		public String getButtonImageUrl() {
			return "wallet.svg";
		}

		@Override
		public SsoAuthenticated handleAuthResponse(String providerName) {
			throw new UnsupportedOperationException();
		}

		@Override
		public String buildAuthUrl(String providerName) {
			throw new UnsupportedOperationException();
		}
	}
}
