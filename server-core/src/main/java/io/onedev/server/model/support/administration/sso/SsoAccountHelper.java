package io.onedev.server.model.support.administration.sso;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

import org.jspecify.annotations.Nullable;

import io.onedev.commons.utils.ExplicitException;
import io.onedev.server.OneDev;
import io.onedev.server.model.Group;
import io.onedev.server.model.SsoAccount;
import io.onedev.server.model.SsoProvider;
import io.onedev.server.model.User;
import io.onedev.server.service.SsoProviderService;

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
		if (user == null || user.isDisabled() || user.getType() != User.Type.ORDINARY || user.isSystem())
			return false;
		if (user.isRoot())
			return true;
		return user.getGroups().stream().anyMatch(Group::isAdministrator);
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
		var ssoProviderService = OneDev.getInstance(SsoProviderService.class);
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
