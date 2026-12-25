package io.onedev.server.model.support.administration.sso;

import java.util.Locale;

import io.onedev.server.OneDev;
import io.onedev.server.model.SsoAccount;
import io.onedev.server.model.User;
import io.onedev.server.security.SecurityUtils;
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
				.filter(SsoAccountHelper::isWalletAccount)
				.count();
	}

	public static boolean isWalletAccount(SsoAccount ssoAccount) {
		return ssoAccount.getProvider().getConnector().isWalletConnector();
	}

	public static boolean wouldLeaveAdministratorWithoutWallet(User user, SsoAccount ssoAccount) {
		return SecurityUtils.isAdministrator(SecurityUtils.asSubject(user))
				&& isWalletAccount(ssoAccount)
				&& countLinkedWallets(user) <= 1;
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
