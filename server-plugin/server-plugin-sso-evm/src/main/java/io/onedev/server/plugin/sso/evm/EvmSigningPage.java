package io.onedev.server.plugin.sso.evm;

import org.apache.shiro.authc.AuthenticationException;
import org.apache.wicket.RestartResponseException;
import org.apache.wicket.markup.head.CssHeaderItem;
import org.apache.wicket.markup.head.IHeaderResponse;
import org.apache.wicket.markup.html.basic.Label;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.request.http.WebResponse;
import org.apache.wicket.request.mapper.parameter.PageParameters;

import io.onedev.server.OneDev;
import io.onedev.server.model.SsoProvider;
import io.onedev.server.model.support.administration.sso.WalletSsoChallenge;
import io.onedev.server.service.SsoProviderService;
import io.onedev.server.web.page.security.LoginPage;
import io.onedev.server.web.page.security.SsoProcessPage;
import io.onedev.server.web.page.simple.SimplePage;

/**
 * Wicket page that handles Web3 wallet connection and message signing.
 * 
 * This page is displayed when a user initiates Web3 authentication.
 * It uses JavaScript to connect to the user's wallet and sign the SIWE message.
 */
public class EvmSigningPage extends SimplePage {

	private static final long serialVersionUID = 1L;

	private final String providerName;
	private final String nonce;
	private final String statement;
	private final int expiration;
	private final String callbackUrl;
	private final String domain;
	private final String uri;

	public EvmSigningPage(PageParameters params) {
		super(params);
		
		this.providerName = params.get("provider").toOptionalString();
		if (this.providerName == null || this.providerName.isBlank())
			throw new RestartResponseException(new LoginPage("Invalid wallet SSO provider"));

		try {
			SsoProvider provider = OneDev.getInstance(SsoProviderService.class).find(this.providerName);
			if (provider == null || !(provider.getConnector() instanceof EvmConnector evmConnector))
				throw new AuthenticationException("Unable to find EVM wallet SSO provider: " + this.providerName);
			evmConnector.validateConfiguration();
			WalletSsoChallenge challenge = WalletSsoChallenge.getRequired(this.providerName);

			this.nonce = challenge.getNonce();
			this.statement = evmConnector.getSignInStatement();
			this.expiration = challenge.getLifetimeSeconds();
			this.uri = challenge.getUri();
			this.domain = challenge.getDomain();
			this.callbackUrl = this.uri + "/" + SsoProcessPage.MOUNT_PATH + "/"
					+ SsoProcessPage.STAGE_CALLBACK + "/" + this.providerName;
		} catch (AuthenticationException e) {
			throw new RestartResponseException(new LoginPage(e.getMessage()));
		}
	}
	
	@Override
	protected void onInitialize() {
		super.onInitialize();
		
		// Add Wicket components for the template
		add(new Label("nonce", getNonce()));
		add(new Label("statement", getStatement()));
		add(new Label("domain", getDomain()));
		add(new Label("uri", getUri()));
		add(new Label("callbackUrl", getCallbackUrl()));
		add(new Label("expiration", String.valueOf(getExpiration())));
		
		// Add the callback form (action will be set by JavaScript)
		Form<Void> callbackForm = new Form<>("callbackForm");
		add(callbackForm);
	}

	@Override
	protected void onConfigure() {
		super.onConfigure();
		if (getResponse() instanceof WebResponse response) {
			applyWalletSigningSecurityHeaders(response);
		}
	}

	static void applyWalletSigningSecurityHeaders(WebResponse response) {
		response.setHeader("Cache-Control", "no-store");
		response.setHeader("Referrer-Policy", "no-referrer");
		response.setHeader(
				"Content-Security-Policy",
				"frame-ancestors 'none'; connect-src 'self'; object-src 'none'; base-uri 'self'");
		response.setHeader("X-Frame-Options", "DENY");
	}

	/**
	 * Returns the nonce for use in the HTML template.
	 */
	public String getNonce() {
		return nonce;
	}

	/**
	 * Returns the statement for use in the HTML template.
	 */
	public String getStatement() {
		return statement != null ? statement : "Sign in to GSG";
	}

	/**
	 * Returns the expiration time in seconds.
	 */
	public int getExpiration() {
		return expiration;
	}

	/**
	 * Returns the callback URL for form submission.
	 */
	public String getCallbackUrl() {
		return callbackUrl;
	}

	/**
	 * Returns the domain for the SIWE message.
	 */
	public String getDomain() {
		return domain;
	}

	/**
	 * Returns the URI for the SIWE message.
	 */
	public String getUri() {
		return uri;
	}

	@Override
	protected String getTitle() {
		return "Sign In with GSG Wallet";
	}

	@Override
	protected String getSubTitle() {
		return "Connect your wallet to authenticate";
	}

	@Override
	public void renderHead(IHeaderResponse response) {
		super.renderHead(response);
		
		// Add basic styles
		response.render(CssHeaderItem.forCSS(getStyles(), "web3-signin-styles"));
	}

	private String getStyles() {
		return """
			body {
				font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;
				background: linear-gradient(135deg, #1a1a2e 0%, #16213e 100%);
				min-height: 100vh;
				margin: 0;
				display: flex;
				align-items: center;
				justify-content: center;
			}
			.signin-container {
				background: #fff;
				padding: 40px;
				border-radius: 16px;
				box-shadow: 0 10px 40px rgba(0,0,0,0.3);
				max-width: 420px;
				width: 90%;
				text-align: center;
			}
			.logo {
				font-size: 48px;
				margin-bottom: 20px;
			}
			h2 {
				color: #1a1a2e;
				margin: 0 0 10px 0;
				font-size: 24px;
			}
			.subtitle {
				color: #666;
				margin-bottom: 30px;
			}
			.wallet-btn {
				display: inline-flex;
				align-items: center;
				justify-content: center;
				gap: 10px;
				padding: 14px 28px;
				font-size: 16px;
				font-weight: 600;
				cursor: pointer;
				background: linear-gradient(135deg, #667eea 0%, #764ba2 100%);
				color: white;
				border: none;
				border-radius: 12px;
				transition: transform 0.2s, box-shadow 0.2s;
				width: 100%;
			}
			.wallet-btn:hover {
				transform: translateY(-2px);
				box-shadow: 0 6px 20px rgba(102, 126, 234, 0.4);
			}
			.wallet-btn:disabled {
				background: #ccc;
				cursor: not-allowed;
				transform: none;
				box-shadow: none;
			}
			.wallet-btn .icon {
				font-size: 24px;
			}
			.status {
				margin-top: 20px;
				padding: 12px;
				border-radius: 8px;
				font-size: 14px;
			}
			.status.info {
				background: #e3f2fd;
				color: #1565c0;
			}
			.status.error {
				background: #ffebee;
				color: #c62828;
			}
			.status.success {
				background: #e8f5e9;
				color: #2e7d32;
			}
			.hidden {
				display: none;
			}
			.address-display {
				margin-top: 15px;
				padding: 10px;
				background: #f5f5f5;
				border-radius: 8px;
				font-family: monospace;
				font-size: 14px;
				word-break: break-all;
			}
			.cancel-link {
				display: block;
				margin-top: 20px;
				color: #666;
				text-decoration: none;
			}
			.cancel-link:hover {
				text-decoration: underline;
			}
		""";
	}

}
