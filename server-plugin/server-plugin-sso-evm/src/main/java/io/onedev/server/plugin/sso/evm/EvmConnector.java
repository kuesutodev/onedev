package io.onedev.server.plugin.sso.evm;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.constraints.NotEmpty;

import org.apache.shiro.authc.AuthenticationException;
import org.apache.wicket.request.cycle.RequestCycle;
import org.web3j.crypto.Keys;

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
 * SSO Connector for EVM wallet authentication using Sign-In with Ethereum (SIWE).
 * 
 * This connector allows users to authenticate using their EVM-compatible wallet (e.g., MetaMask)
 * by signing a message with their private key. Supports Ethereum, Polygon, Arbitrum, Optimism, BSC, etc.
 * No external API keys or services are required.
 * 
 * @see <a href="https://eips.ethereum.org/EIPS/eip-4361">EIP-4361: Sign-In with Ethereum</a>
 */
@Editable(name="EVM Wallet (SIWE)", order=250, 
	description="Sign in with EVM-compatible wallet using EIP-4361 (SIWE). " +
				"Supports MetaMask and other EVM wallets (Ethereum, Polygon, Arbitrum, etc.). No API keys required.")
@ClassValidating
public class EvmConnector extends SsoConnector implements Validatable {

	private static final long serialVersionUID = 1L;

	private String signInStatement = "Sign in to GSG";
	
	private int nonceExpirationSeconds = 300;
	
	private String allowedChainIds = "1,137,42161,10,56";
	
	private String buttonImageUrl;
	
	private boolean enableWhitelist = false;
	
	private String whitelistedAddresses;
	
	private boolean disablePasswordLogin = false;

	public EvmConnector() {
		buttonImageUrl = "/wicket/resource/" + EvmConnector.class.getName() + "/wallet.svg";
	}

	/**
	 * Checks if any EvmConnector has disabled password login.
	 * This can be used by the login page to hide the password form.
	 * 
	 * @return true if password login should be disabled
	 */
	public static boolean isPasswordLoginDisabled() {
		try {
			var ssoProviderService = OneDev.getInstance(
				io.onedev.server.service.SsoProviderService.class);
			for (var provider : ssoProviderService.query()) {
				if (provider.getConnector() instanceof EvmConnector) {
					EvmConnector web3 = (EvmConnector) provider.getConnector();
					if (web3.isDisablePasswordLogin()) {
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

	@Editable(order=300, description="Comma-separated list of allowed EVM chain IDs, or '*' to allow any chain. " +
			"Common values: 1 (Ethereum), 137 (Polygon), 42161 (Arbitrum), 10 (Optimism), 56 (BSC)")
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
		description="List of EVM addresses allowed to sign in (one per line). " +
			"Only used when 'Enable Address Whitelist' is checked. Addresses are case-insensitive.")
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
	 * Parses the allowed chain IDs from the configuration string.
	 */
	/**
	 * Checks if all chains are allowed (wildcard '*' is used).
	 */
	public boolean isAllChainsAllowed() {
		return allowedChainIds != null && allowedChainIds.trim().equals("*");
	}

	public List<Long> getParsedAllowedChainIds() {
		List<Long> chainIds = new ArrayList<>();
		if (allowedChainIds != null && !isAllChainsAllowed()) {
			for (String id : allowedChainIds.split(",", -1)) {
				try {
					long chainId = Long.parseLong(id.trim());
					if (chainId <= 0)
						throw new NumberFormatException();
					chainIds.add(chainId);
				} catch (NumberFormatException e) {
					throw new AuthenticationException("Allowed chain IDs must be positive integers, or '*' alone");
				}
			}
		}
		return chainIds;
	}

	/**
	 * Parses the whitelisted addresses into a normalized set (lowercase).
	 * Returns empty set if no whitelist is configured.
	 */
	public Set<String> getParsedWhitelistedAddresses() {
		Set<String> addresses = new HashSet<>();
		if (whitelistedAddresses != null && !whitelistedAddresses.isBlank()) {
			for (String line : whitelistedAddresses.split("\\r?\\n")) {
				String addr = line.trim().toLowerCase(Locale.ROOT);
				if (!addr.isEmpty()) {
					if (!SiweVerifier.isValidAddress(addr))
						throw new AuthenticationException("Whitelist contains an invalid EVM address");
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
		return address != null && whitelist.contains(address.toLowerCase(Locale.ROOT));
	}

	@Override
	public String buildAuthUrl(String providerName) {
		validateConfiguration();
		String serverUrl = OneDev.getInstance(SettingService.class).getSystemSetting().getServerUrl();
		WalletSsoChallenge.issue(providerName, serverUrl, nonceExpirationSeconds);
		
		// Challenge parameters stay server-side in WalletSsoChallenge rather than URL query strings
		return serverUrl + "/~evm-signin/" + providerName;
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
		
		if (message == null || message.isBlank()) {
			throw new AuthenticationException("Missing SIWE message");
		}
		if (signature == null || signature.isBlank()) {
			throw new AuthenticationException("Missing signature");
		}
		
		// Parse the SIWE message
		SiweMessage siwe = SiweMessage.parse(message);
		
		// Validate the message
		siwe.validate(challenge.getNonce(), challenge.getDomain());
		challenge.validateProof(siwe.getNonce(), siwe.getDomain(), siwe.getUri(), siwe.getIssuedAt());
		if (!signInStatement.equals(siwe.getStatement())) {
			throw new AuthenticationException("Wallet sign-in statement mismatch");
		}
		
		// Validate chain ID (skip if wildcard '*' is used)
		if (!isAllChainsAllowed()) {
			List<Long> allowed = getParsedAllowedChainIds();
			if (!allowed.contains(siwe.getChainId())) {
				throw new AuthenticationException("Unsupported blockchain network (Chain ID: " + siwe.getChainId() + ")");
			}
		}
		
		// Verify the signature
		if (!SiweVerifier.verify(siwe, signature)) {
			throw new AuthenticationException("Invalid signature");
		}
		
		// Get checksummed address
		String address = Keys.toChecksumAddress(siwe.getAddress());
		
		// Check whitelist
		if (!isAddressWhitelisted(address)) {
			throw new AuthenticationException("Address " + address + " is not authorized to access this system. " +
				"Please contact an administrator to request access.");
		}
		
		// Create shortened display name (0x1234...5678)
		String shortAddress = address.substring(0, 6) + "..." + address.substring(38);
		
		// Generate a wallet-based email to satisfy the system's email requirement
		// This email is not usable for actual communication but allows account creation
		// Keep the persisted identifier stable; core never reconciles wallet placeholder emails.
		String walletEmail = address.toLowerCase(Locale.ROOT) + "@gsg.local";
		
		// Return the authenticated user info
		// subject = full address (unique identifier)
		// userName = shortened address for display
		// email = wallet-based email (allows direct account creation without prompts)
		// fullName = null
		// groups = null
		// sshKeys = null
		return new SsoAuthenticated(
			address,        // subject
			shortAddress,   // userName  
			walletEmail,    // email - wallet-based placeholder
			null,           // fullName
			null,           // groupNames
			null            // sshKeys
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
	 * Validates that an admin user has linked a Web3 account before disabling password login.
	 * This prevents admins from accidentally locking themselves out.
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
			// Check if the current user (session or API token owner) has a permitted linked wallet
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
