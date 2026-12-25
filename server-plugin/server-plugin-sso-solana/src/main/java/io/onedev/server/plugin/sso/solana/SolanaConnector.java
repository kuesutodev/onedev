package io.onedev.server.plugin.sso.solana;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.constraints.NotEmpty;

import org.apache.shiro.authc.AuthenticationException;
import org.apache.wicket.request.cycle.RequestCycle;

import io.onedev.server.OneDev;
import io.onedev.server.annotation.ClassValidating;
import io.onedev.server.annotation.Editable;
import io.onedev.server.annotation.Multiline;
import io.onedev.server.model.User;
import io.onedev.server.model.support.administration.sso.SsoAccountHelper;
import io.onedev.server.model.support.administration.sso.SsoAuthenticated;
import io.onedev.server.model.support.administration.sso.SsoConnector;
import io.onedev.server.model.support.administration.sso.WalletSsoChallenge;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.SettingService;
import io.onedev.server.validation.Validatable;

/**
 * SSO Connector for Solana wallet authentication using Sign-In with Solana (SIWS).
 * 
 * This connector allows users to authenticate using their Solana wallet (e.g., Phantom, Solflare)
 * by signing a message with their private key. No external API keys or services are required.
 * 
 * @see <a href="https://github.com/phantom/sign-in-with-solana">Sign-In with Solana</a>
 */
@Editable(name="Solana Wallet (SIWS)", order=260, 
	description="Sign in with Solana wallet using Sign-In with Solana (SIWS). " +
				"Supports Phantom, Solflare, and other Solana wallets. No API keys required.")
@ClassValidating
public class SolanaConnector extends SsoConnector implements Validatable {

	private static final long serialVersionUID = 1L;

	private String signInStatement = "Sign in to GSG";
	
	private int nonceExpirationSeconds = 300;
	
	private String allowedChainIds = "mainnet";
	
	private String buttonImageUrl;
	
	private boolean enableWhitelist = false;
	
	private String whitelistedAddresses;
	
	private boolean disablePasswordLogin = false;

	public SolanaConnector() {
		buttonImageUrl = "/wicket/resource/" + SolanaConnector.class.getName() + "/solana.svg";
	}

	/**
	 * Checks if any SolanaConnector has disabled password login.
	 * This can be used by the login page to hide the password form.
	 * 
	 * @return true if password login should be disabled
	 */
	public static boolean isPasswordLoginDisabled() {
		try {
			var ssoProviderService = OneDev.getInstance(
				io.onedev.server.service.SsoProviderService.class);
			for (var provider : ssoProviderService.query()) {
				if (provider.getConnector() instanceof SolanaConnector) {
					SolanaConnector solana = (SolanaConnector) provider.getConnector();
					if (solana.isDisablePasswordLogin()) {
						return true;
					}
				}
			}
		} catch (Exception e) {
			// Service not available, ignore
		}
		return false;
	}

	@Editable(order=100, description="The message shown to users when signing. " +
			"This appears in their wallet's signature request.")
	@NotEmpty
	public String getSignInStatement() {
		return signInStatement;
	}

	public void setSignInStatement(String signInStatement) {
		this.signInStatement = signInStatement;
	}

	@Editable(order=200, description="How long the authentication nonce is valid (in seconds). " +
			"Users must complete signing within this time.")
	public int getNonceExpirationSeconds() {
		return nonceExpirationSeconds;
	}

	public void setNonceExpirationSeconds(int nonceExpirationSeconds) {
		this.nonceExpirationSeconds = nonceExpirationSeconds;
	}

	@Editable(order=300, description="Comma-separated list of allowed Solana chain IDs, or '*' to allow any. " +
			"Valid values: mainnet, testnet, devnet, localnet")
	@NotEmpty
	public String getAllowedChainIds() {
		return allowedChainIds;
	}

	public void setAllowedChainIds(String allowedChainIds) {
		this.allowedChainIds = allowedChainIds;
	}

	@Editable(order=400, name="Enable Address Whitelist", group="Access Control",
		description="When enabled, only addresses in the whitelist below will be allowed to sign in. " +
			"When disabled, any wallet address can authenticate.")
	public boolean isEnableWhitelist() {
		return enableWhitelist;
	}

	public void setEnableWhitelist(boolean enableWhitelist) {
		this.enableWhitelist = enableWhitelist;
	}

	@Editable(order=450, name="Whitelisted Addresses", group="Access Control",
		description="List of Solana addresses allowed to sign in (one per line). " +
			"Only used when 'Enable Address Whitelist' is checked.")
	@Multiline
	public String getWhitelistedAddresses() {
		return whitelistedAddresses;
	}

	public void setWhitelistedAddresses(String whitelistedAddresses) {
		this.whitelistedAddresses = whitelistedAddresses;
	}

	@Editable(order=500, name="Disable Password Login", group="Access Control",
		description="When enabled, password authentication is rejected for web login, API/Git Basic auth, and password-based account linking. " +
			"Linked SSO accounts and access tokens remain usable. Offline recovery: bin/enable-internal-login.sh. " +
			"WARNING: Make sure you have at least one admin wallet address whitelisted before enabling this!")
	public boolean isDisablePasswordLogin() {
		return disablePasswordLogin;
	}

	public void setDisablePasswordLogin(boolean disablePasswordLogin) {
		this.disablePasswordLogin = disablePasswordLogin;
	}

	@Override
	public boolean isWalletConnector() {
		return true;
	}

	@Override
	public boolean isPasswordAuthenticationDisabled() {
		return disablePasswordLogin;
	}

	@Override
	public void enablePasswordAuthentication() {
		disablePasswordLogin = false;
	}

	@Override
	public boolean isSubjectPermitted(String subject) {
		return isAddressWhitelisted(subject);
	}

	@Editable(order=10000, group="More Settings", description="Image URL for the login button")
	@NotEmpty
	@Override
	public String getButtonImageUrl() {
		return buttonImageUrl;
	}

	public void setButtonImageUrl(String buttonImageUrl) {
		this.buttonImageUrl = buttonImageUrl;
	}

	/**
	 * Checks if all chains are allowed (wildcard '*' is used).
	 */
	public boolean isAllChainsAllowed() {
		return allowedChainIds != null && allowedChainIds.trim().equals("*");
	}

	/**
	 * Parses the allowed chain IDs from the configuration string.
	 */
	public Set<String> getParsedAllowedChainIds() {
		Set<String> chainIds = new HashSet<>();
		if (allowedChainIds != null && !isAllChainsAllowed()) {
			for (String id : allowedChainIds.split(",", -1)) {
				String trimmed = id.trim().toLowerCase(Locale.ROOT);
				if (!Set.of("mainnet", "testnet", "devnet", "localnet").contains(trimmed))
					throw new AuthenticationException("Allowed Solana chains must be mainnet, testnet, devnet, localnet, or '*' alone");
				chainIds.add(trimmed);
			}
		}
		return chainIds;
	}

	/**
	 * Parses the whitelisted addresses into a normalized set.
	 * Returns empty set if no whitelist is configured.
	 */
	public Set<String> getParsedWhitelistedAddresses() {
		Set<String> addresses = new HashSet<>();
		if (whitelistedAddresses != null && !whitelistedAddresses.isBlank()) {
			for (String line : whitelistedAddresses.split("\\r?\\n")) {
				String addr = line.trim();
				if (!addr.isEmpty()) {
					if (!SiwsVerifier.isValidAddress(addr))
						throw new AuthenticationException("Whitelist contains an invalid Solana public key");
					addresses.add(addr);
				}
			}
		}
		return addresses;
	}

	/**
	 * Checks if an address is whitelisted. Returns true if:
	 * - Whitelist is disabled (enableWhitelist = false), OR
	 * - The address is in the whitelist
	 */
	public boolean isAddressWhitelisted(String address) {
		// If whitelist is disabled, allow all addresses
		if (!enableWhitelist) {
			return true;
		}
		Set<String> whitelist = getParsedWhitelistedAddresses();
		return whitelist.contains(address);
	}

	@Override
	public String buildAuthUrl(String providerName) {
		validateConfiguration();
		String serverUrl = OneDev.getInstance(SettingService.class).getSystemSetting().getServerUrl();
		WalletSsoChallenge.issue(providerName, serverUrl, nonceExpirationSeconds);
		
		// Challenge parameters stay server-side in WalletSsoChallenge rather than URL query strings
		return serverUrl + "/~solana-signin/" + providerName;
	}

	@Override
	public SsoAuthenticated handleAuthResponse(String providerName) {
		var challenge = WalletSsoChallenge.consume(providerName);
		validateConfiguration();
		HttpServletRequest request = (HttpServletRequest) RequestCycle.get()
			.getRequest().getContainerRequest();
		
		// Get message and signature from the request
		String message = request.getParameter("message");
		String signature = request.getParameter("signature");
		String address = request.getParameter("address");
		
		if (message == null || message.isBlank()) {
			throw new AuthenticationException("Missing SIWS message");
		}
		if (signature == null || signature.isBlank()) {
			throw new AuthenticationException("Missing signature");
		}
		if (address == null || address.isBlank()) {
			throw new AuthenticationException("Missing wallet address");
		}
		
		// Parse the SIWS message
		SiwsMessage siws = SiwsMessage.parse(message);
		
		// Validate the message
		siws.validate(challenge.getNonce(), challenge.getDomain());
		challenge.validateProof(siws.getNonce(), siws.getDomain(), siws.getUri(), siws.getIssuedAt());
		if (!signInStatement.equals(siws.getStatement())) {
			throw new AuthenticationException("Wallet sign-in statement mismatch");
		}
		
		// Validate chain ID (skip if wildcard '*' is used)
		if (!isAllChainsAllowed()) {
			Set<String> allowed = getParsedAllowedChainIds();
			if (!allowed.contains(siws.getChainId().toLowerCase(Locale.ROOT))) {
				throw new AuthenticationException("Unsupported Solana network (Chain ID: " + siws.getChainId() + ")");
			}
		}
		
		// Verify the signature using Ed25519
		if (!SiwsVerifier.verify(message, signature, address)) {
			throw new AuthenticationException("Invalid signature");
		}
		
		// Verify that the address in message matches the claimed address
		if (!address.equals(siws.getAddress())) {
			throw new AuthenticationException("Address mismatch between message and request");
		}
		
		// Check whitelist
		if (!isAddressWhitelisted(address)) {
			throw new AuthenticationException("Address " + address + " is not authorized to access this system. " +
				"Please contact an administrator to request access.");
		}
		
		// Create shortened display nickname and path-safe default login name
		String shortAddress = address.length() > 8 
			? address.substring(0, 4) + "..." + address.substring(address.length() - 4)
			: address;
		String defaultUserName = (address.length() > 8
			? address.substring(0, 4) + "_" + address.substring(address.length() - 4)
			: address).toLowerCase(Locale.ROOT);
		
		// Generate a wallet-based email to satisfy the system's email requirement
		// Format: address@solana.local
		String walletEmail = address + "@solana.local";
		
		// Return the authenticated user info
		return new SsoAuthenticated(
			address,          // subject (unique identifier)
			defaultUserName,  // userName (path-safe login handle)
			walletEmail,      // email (placeholder)
			shortAddress,     // fullName (Nickname)
			null,             // groupNames
			null              // sshKeys
		);
	}

	@Override
	public void validateConfiguration() {
		if (signInStatement == null || signInStatement.isBlank()
				|| signInStatement.indexOf('\r') >= 0 || signInStatement.indexOf('\n') >= 0)
			throw new AuthenticationException("Wallet sign-in statement must be a single non-empty line");
		if (nonceExpirationSeconds <= 0)
			throw new AuthenticationException("Wallet challenge lifetime must be positive");
		if (!isAllChainsAllowed() && getParsedAllowedChainIds().isEmpty())
			throw new AuthenticationException("Configure allowed chain IDs or '*' explicitly");
		if (enableWhitelist && getParsedWhitelistedAddresses().isEmpty())
			throw new AuthenticationException("An enabled whitelist must contain a valid address");
	}

	/**
	 * Validates that an admin user has linked a Solana account before disabling password login.
	 */
	@Override
	public boolean isValid(ConstraintValidatorContext context) {
		try {
			validateConfiguration();
		} catch (AuthenticationException e) {
			context.disableDefaultConstraintViolation();
			context.buildConstraintViolationWithTemplate(e.getMessage()).addConstraintViolation();
			return false;
		}
		if (disablePasswordLogin) {
			User currentUser = SecurityUtils.getUser();
			if (currentUser == null) {
				context.disableDefaultConstraintViolation();
				context.buildConstraintViolationWithTemplate(
					"You must be logged in to enable 'Disable Password Login'")
					.addPropertyNode("disablePasswordLogin")
					.addConstraintViolation();
				return false;
			}
			
			boolean hasPermittedWallet = SsoAccountHelper.hasLinkedWallet(currentUser);
			
			if (!hasPermittedWallet) {
				context.disableDefaultConstraintViolation();
				context.buildConstraintViolationWithTemplate(
					"You must link your account to at least one permitted wallet before enabling 'Disable Password Login'. " +
					"First, save this connector without the option enabled, then log in using your wallet " +
					"and link it to your account (ensuring its address is whitelisted if whitelist is enabled). After that, you can enable this option.")
					.addPropertyNode("disablePasswordLogin")
					.addConstraintViolation();
				return false;
			}
		}
		return true;
	}

}
