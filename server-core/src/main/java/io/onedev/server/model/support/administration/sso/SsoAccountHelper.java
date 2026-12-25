package io.onedev.server.model.support.administration.sso;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import io.onedev.commons.loader.AppLoader;
import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.OneDev;
import io.onedev.server.model.AbstractEntity;
import io.onedev.server.model.Group;
import io.onedev.server.model.Membership;
import io.onedev.server.model.SsoAccount;
import io.onedev.server.model.SsoProvider;
import io.onedev.server.model.User;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.SsoProviderService;
import io.onedev.server.service.UserService;

public class SsoAccountHelper {

	/** Only an explicit link request for the authenticated account bypasses the login redirect. */
	public static boolean isLinkRequest(User currentUser, Long linkUserId) {
		return currentUser != null && currentUser.getType() == User.Type.ORDINARY
				&& !currentUser.isDisabled() && linkUserId != null && linkUserId.equals(currentUser.getId());
	}

	public static boolean hasLinkedWallet(User user) {
		return countLinkedWallets(user) != 0;
	}

	public static int countLinkedWallets(User user) {
		return (int) user.getSsoAccounts().stream()
				.filter(SsoAccountHelper::isPermittedWalletAccount)
				.count();
	}

	public static boolean isWalletAccount(SsoAccount ssoAccount) {
		return ssoAccount.getProvider().getConnector().isWalletConnector();
	}

	public static boolean isPermittedWalletAccount(SsoAccount ssoAccount) {
		return isWalletAccount(ssoAccount)
				&& ssoAccount.getProvider().getConnector().isSubjectPermitted(ssoAccount.getSubject());
	}

	public static boolean isActiveOrdinaryAdministrator(User user) {
		return isActiveOrdinaryAdministrator(user, m -> true, Group::isAdministrator);
	}

	private static boolean isActiveOrdinaryAdministrator(
			User user,
			Predicate<Membership> includeMembership,
			Predicate<Group> groupIsAdmin) {
		if (user == null || user.isDisabled() || user.getType() != User.Type.ORDINARY || user.isSystem())
			return false;
		if (user.isRoot())
			return true;
		return user.getMemberships().stream()
				.filter(Objects::nonNull)
				.filter(includeMembership)
				.map(Membership::getGroup)
				.filter(Objects::nonNull)
				.anyMatch(groupIsAdmin);
	}

	@Nullable
	private static <T> T getServiceIfReady(Class<T> serviceClass) {
		try {
			return OneDev.getInstance(serviceClass);
		} catch (NullPointerException e) {
			if (AppLoader.injector == null)
				return null;
			throw e;
		}
	}

	public static boolean isWalletAdminRequired() {
		if (isPasswordAuthenticationDisabled())
			return true;
		var settingService = getServiceIfReady(SettingService.class);
		var ssoProviderService = getServiceIfReady(SsoProviderService.class);
		if (settingService == null || ssoProviderService == null)
			return false;
		var securitySetting = settingService.getSecuritySetting();
		if (securitySetting == null || !securitySetting.isDisableInternalLogin())
			return false;
		var providers = ssoProviderService.query();
		return !providers.isEmpty() && providers.stream().allMatch(p -> p.getConnector().isWalletConnector());
	}

	public static Collection<User> queryAllUsersSafely(@Nullable UserService userService) {
		UserService resolved = userService != null ? userService : getServiceIfReady(UserService.class);
		return resolved != null ? resolved.query() : List.of();
	}

	public static void ensureRemainingAdminsRetainPermittedWallet(
			boolean walletAdminRequired,
			Collection<User> allUsers,
			Predicate<User> remainsActiveOrdinaryAdministrator) {
		if (!walletAdminRequired)
			return;
		boolean anyAdminPermitted = allUsers.stream()
				.filter(Objects::nonNull)
				.filter(remainsActiveOrdinaryAdministrator)
				.anyMatch(SsoAccountHelper::hasLinkedWallet);
		if (!anyAdminPermitted) {
			throw new ExplicitException(
					"At least one active administrator must retain a permitted linked wallet while password login is disabled");
		}
	}

	public static void ensureAdminWalletPreservedAfterUserRemoval(
			boolean walletAdminRequired,
			User targetUser,
			Collection<User> allUsers) {
		if (!walletAdminRequired || !isActiveOrdinaryAdministrator(targetUser))
			return;
		ensureRemainingAdminsRetainPermittedWallet(
				true,
				allUsers,
				candidate -> !sameEntity(candidate, targetUser)
						&& isActiveOrdinaryAdministrator(candidate));
	}

	public static void ensureAdminWalletPreservedAfterUserMutation(
			boolean walletAdminRequired,
			User mutatedUser,
			Collection<User> allUsers) {
		if (!walletAdminRequired || isActiveOrdinaryAdministrator(mutatedUser))
			return;
		ensureRemainingAdminsRetainPermittedWallet(
				true,
				allUsers,
				candidate -> !sameEntity(candidate, mutatedUser)
						&& isActiveOrdinaryAdministrator(candidate));
	}

	public static void ensureAdminWalletPreservedAfterMembershipsRemoval(
			boolean walletAdminRequired,
			Collection<Membership> removedMemberships,
			Collection<User> allUsers) {
		if (!walletAdminRequired)
			return;
		boolean touchesAdminGroup = removedMemberships.stream()
				.filter(Objects::nonNull)
				.map(Membership::getGroup)
				.filter(Objects::nonNull)
				.anyMatch(Group::isAdministrator);
		if (!touchesAdminGroup)
			return;
		ensureRemainingAdminsRetainPermittedWallet(
				true,
				allUsers,
				candidate -> isActiveOrdinaryAdministrator(
						candidate,
						membership -> removedMemberships.stream().noneMatch(removed -> sameEntity(removed, membership)),
						Group::isAdministrator));
	}

	public static void ensureAdminWalletPreservedAfterGroupMutation(
			boolean walletAdminRequired,
			Group mutatedGroup,
			boolean deleted,
			Collection<User> allUsers) {
		if (!walletAdminRequired || mutatedGroup == null)
			return;
		if (!deleted && mutatedGroup.isAdministrator())
			return;
		if (deleted && !mutatedGroup.isAdministrator())
			return;
		ensureRemainingAdminsRetainPermittedWallet(
				true,
				allUsers,
				candidate -> isActiveOrdinaryAdministrator(
						candidate,
						m -> true,
						group -> sameEntity(group, mutatedGroup)
								? (!deleted && mutatedGroup.isAdministrator())
								: group.isAdministrator()));
	}

	private static boolean sameEntity(@Nullable AbstractEntity left, @Nullable AbstractEntity right) {
		if (left == right)
			return true;
		if (left == null || right == null)
			return false;
		if (left.getId() != null && right.getId() != null)
			return left.getId().equals(right.getId());
		return left.equals(right);
	}

	public static boolean wouldLeaveAdministratorWithoutWallet(User user, SsoAccount ssoAccount) {
		return isActiveOrdinaryAdministrator(user)
				&& isPermittedWalletAccount(ssoAccount)
				&& countLinkedWallets(user) <= 1;
	}

	public static boolean wouldLeaveAdministratorWithoutWallet(SsoProvider providerToDelete) {
		for (var account : providerToDelete.getAccounts()) {
			var user = account.getUser();
			if (isActiveOrdinaryAdministrator(user) && isPermittedWalletAccount(account)) {
				boolean hasOtherPermittedWallet = user.getSsoAccounts().stream()
						.filter(other -> !other.getProvider().equals(providerToDelete))
						.anyMatch(SsoAccountHelper::isPermittedWalletAccount);
				if (!hasOtherPermittedWallet)
					return true;
			}
		}
		return false;
	}

	public static void ensureAdminWalletAccessPreserved(
			SsoProvider savingProvider,
			Collection<SsoProvider> existingProviders,
			@Nullable User currentActor,
			Collection<User> allUsers) {
		List<SsoProvider> effectiveProviders = new ArrayList<>();
		for (var provider : existingProviders) {
			if (!sameProvider(provider, savingProvider))
				effectiveProviders.add(provider);
		}
		effectiveProviders.add(savingProvider);

		boolean passwordDisabled = effectiveProviders.stream()
				.anyMatch(p -> p.getConnector().isWalletConnector()
						&& p.getConnector().isPasswordAuthenticationDisabled());
		if (!passwordDisabled)
			return;

		if (currentActor != null) {
			if (!isActiveOrdinaryAdministrator(currentActor)
					|| !hasPermittedWalletUnder(currentActor, savingProvider, effectiveProviders)) {
				throw new ExplicitException(
						"You must link at least one wallet permitted by the active wallet SSO configuration before disabling password login");
			}
			return;
		}

		boolean anyAdminPermitted = allUsers.stream()
				.filter(SsoAccountHelper::isActiveOrdinaryAdministrator)
				.anyMatch(admin -> hasPermittedWalletUnder(admin, savingProvider, effectiveProviders));
		if (!anyAdminPermitted) {
			throw new ExplicitException(
					"At least one active administrator must retain a permitted linked wallet while password login is disabled");
		}
	}

	public static void ensureRemainingProvidersPreserveAdminWallet(
			Collection<SsoProvider> remainingProviders,
			Collection<User> allUsers) {
		boolean passwordDisabled = remainingProviders.stream()
				.anyMatch(p -> p.getConnector().isWalletConnector()
						&& p.getConnector().isPasswordAuthenticationDisabled());
		if (!passwordDisabled)
			return;

		boolean anyAdminPermitted = allUsers.stream()
				.filter(SsoAccountHelper::isActiveOrdinaryAdministrator)
				.anyMatch(admin -> admin.getSsoAccounts().stream()
						.filter(acc -> remainingProviders.stream().anyMatch(p -> sameProvider(p, acc.getProvider())))
						.anyMatch(SsoAccountHelper::isPermittedWalletAccount));
		if (!anyAdminPermitted) {
			throw new ExplicitException(
					"Cannot delete SSO provider while password login remains disabled without any permitted administrator wallet");
		}
	}

	private static boolean hasPermittedWalletUnder(
			User user,
			SsoProvider updatedProvider,
			Collection<SsoProvider> effectiveProviders) {
		for (var account : user.getSsoAccounts()) {
			SsoProvider accountProvider = sameProvider(account.getProvider(), updatedProvider)
					? updatedProvider
					: account.getProvider();
			boolean activeProvider = effectiveProviders.stream()
					.anyMatch(p -> sameProvider(p, accountProvider));
			if (activeProvider
					&& accountProvider.getConnector().isWalletConnector()
					&& accountProvider.getConnector().isSubjectPermitted(account.getSubject())) {
				return true;
			}
		}
		return false;
	}

	private static boolean sameProvider(SsoProvider left, SsoProvider right) {
		if (left == right)
			return true;
		if (left == null || right == null)
			return false;
		if (left.getId() != null && right.getId() != null)
			return left.getId().equals(right.getId());
		return left.getName() != null && left.getName().equals(right.getName());
	}

	public static boolean isPasswordAuthenticationDisabled() {
		var ssoProviderService = getServiceIfReady(SsoProviderService.class);
		if (ssoProviderService == null)
			return false;
		for (var provider : ssoProviderService.query()) {
			if (provider.getConnector().isWalletConnector()
					&& provider.getConnector().isPasswordAuthenticationDisabled())
				return true;
		}
		return false;
	}

	/** Wallet placeholders are persisted identifiers, never evidence of mailbox ownership. */
	public static boolean canReconcileEmail(SsoConnector connector, String email) {
		if (connector.isWalletConnector() || email == null)
			return false;
		var normalized = email.toLowerCase(Locale.ROOT);
		return !normalized.endsWith("@gsg.local") && !normalized.endsWith("@evm.local")
				&& !normalized.endsWith("@solana.local");
	}

	private SsoAccountHelper() {
	}

}
