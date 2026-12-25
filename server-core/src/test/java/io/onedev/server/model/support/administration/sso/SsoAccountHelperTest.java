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

	@Test
	void preventsAdminLockoutAcrossUserGroupAndMembershipMutationsWhenRootIsPasswordOnly() {
		// root (id=1) has only a password and NO linked wallet
		var root = new User();
		root.setId(User.ROOT_ID);
		root.setName("root");

		var adminGroup = new Group();
		adminGroup.setId(20L);
		adminGroup.setName("site-admins");
		adminGroup.setAdministrator(true);

		var backupAdminGroup = new Group();
		backupAdminGroup.setId(21L);
		backupAdminGroup.setName("backup-admins");
		backupAdminGroup.setAdministrator(true);

		var alice = new User();
		alice.setId(2L);
		alice.setName("alice");
		var aliceMembership = new Membership();
		aliceMembership.setId(300L);
		aliceMembership.setUser(alice);
		aliceMembership.setGroup(adminGroup);
		alice.getMemberships().add(aliceMembership);

		var connector = new TestWalletConnector();
		connector.disablePassword = true;
		connector.allowedSubjects = Set.of("0xAliceAdminWallet");

		var provider = new SsoProvider();
		provider.setId(110L);
		provider.setName("evm");
		provider.setConnector(connector);

		var aliceWallet = new SsoAccount();
		aliceWallet.setId(400L);
		aliceWallet.setUser(alice);
		aliceWallet.setProvider(provider);
		aliceWallet.setSubject("0xAliceAdminWallet");
		alice.getSsoAccounts().add(aliceWallet);

		var allUsers = List.of(root, alice);

		// Deleting, disabling, or converting alice while root lacks a wallet must fail closed
		assertThrows(ExplicitException.class, () ->
				SsoAccountHelper.ensureAdminWalletPreservedAfterUserRemoval(true, alice, allUsers));

		alice.setDisabled(true);
		assertThrows(ExplicitException.class, () ->
				SsoAccountHelper.ensureAdminWalletPreservedAfterUserMutation(true, alice, allUsers));
		alice.setDisabled(false);

		alice.setType(User.Type.SERVICE);
		assertThrows(ExplicitException.class, () ->
				SsoAccountHelper.ensureAdminWalletPreservedAfterUserMutation(true, alice, allUsers));
		alice.setType(User.Type.ORDINARY);

		// Removing alice's sole admin group membership must fail closed
		assertThrows(ExplicitException.class, () ->
				SsoAccountHelper.ensureAdminWalletPreservedAfterMembershipsRemoval(
						true, List.of(aliceMembership), allUsers));

		// Clearing admin privilege on adminGroup or deleting adminGroup must fail closed
		adminGroup.setAdministrator(false);
		assertThrows(ExplicitException.class, () ->
				SsoAccountHelper.ensureAdminWalletPreservedAfterGroupMutation(true, adminGroup, false, allUsers));
		adminGroup.setAdministrator(true);
		assertThrows(ExplicitException.class, () ->
				SsoAccountHelper.ensureAdminWalletPreservedAfterGroupMutation(true, adminGroup, true, allUsers));

		// If alice is also a member of backupAdminGroup, removing aliceMembership or deleting adminGroup succeeds
		var secondMembership = new Membership();
		secondMembership.setId(301L);
		secondMembership.setUser(alice);
		secondMembership.setGroup(backupAdminGroup);
		alice.getMemberships().add(secondMembership);
		assertDoesNotThrow(() ->
				SsoAccountHelper.ensureAdminWalletPreservedAfterMembershipsRemoval(
						true, List.of(aliceMembership), allUsers));
		assertDoesNotThrow(() ->
				SsoAccountHelper.ensureAdminWalletPreservedAfterGroupMutation(true, adminGroup, true, allUsers));
		alice.getMemberships().remove(secondMembership);

		// Once root also links a permitted wallet, deleting alice or adminGroup is safe
		var rootWallet = new SsoAccount();
		rootWallet.setId(401L);
		rootWallet.setUser(root);
		rootWallet.setProvider(provider);
		rootWallet.setSubject("0xAliceAdminWallet");
		root.getSsoAccounts().add(rootWallet);
		assertDoesNotThrow(() ->
				SsoAccountHelper.ensureAdminWalletPreservedAfterUserRemoval(true, alice, allUsers));
		assertDoesNotThrow(() ->
				SsoAccountHelper.ensureAdminWalletPreservedAfterGroupMutation(true, adminGroup, true, allUsers));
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
