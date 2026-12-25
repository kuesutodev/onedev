package io.onedev.server.web.page.security;

import static io.onedev.server.model.User.Type.ORDINARY;
import static io.onedev.server.web.translation.Translation._T;

import java.text.MessageFormat;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;

import org.apache.shiro.authc.AuthenticationException;
import org.apache.shiro.authc.DisabledAccountException;
import org.apache.shiro.authc.IncorrectCredentialsException;
import org.apache.shiro.authc.UnknownAccountException;
import org.apache.shiro.authc.UsernamePasswordToken;
import org.apache.wicket.Component;
import org.apache.wicket.RestartResponseAtInterceptPageException;
import org.apache.wicket.RestartResponseException;
import org.apache.wicket.Session;
import org.apache.wicket.markup.html.form.Form;
import org.apache.wicket.markup.html.link.Link;
import org.apache.wicket.markup.html.panel.Fragment;
import org.apache.wicket.model.IModel;
import org.apache.wicket.model.LoadableDetachableModel;
import org.apache.wicket.model.Model;
import org.apache.wicket.request.Url;
import org.apache.wicket.request.cycle.RequestCycle;
import org.apache.wicket.request.flow.RedirectToUrlException;
import org.apache.wicket.request.mapper.parameter.PageParameters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.nimbusds.oauth2.sdk.ParseException;

import io.onedev.commons.utils.StringUtils;
import io.onedev.server.OneDev;
import io.onedev.server.exception.ExceptionUtils;
import io.onedev.server.model.EmailAddress;
import io.onedev.server.model.SsoAccount;
import io.onedev.server.model.SsoProvider;
import io.onedev.server.model.User;
import io.onedev.server.model.support.administration.sso.SsoAccountHelper;
import io.onedev.server.model.support.administration.sso.SsoAuthenticated;
import io.onedev.server.persistence.TransactionService;
import io.onedev.server.security.AuthenticatingService;
import io.onedev.server.security.SecurityUtils;
import io.onedev.server.service.EmailAddressService;
import io.onedev.server.service.MembershipService;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.SshKeyService;
import io.onedev.server.service.SsoAccountService;
import io.onedev.server.service.SsoProviderService;
import io.onedev.server.service.UserService;
import io.onedev.server.util.Path;
import io.onedev.server.util.PathNode;
import io.onedev.server.validation.validator.UserNameValidator;
import io.onedev.server.web.WebSession;
import io.onedev.server.web.component.tabbable.ActionTab;
import io.onedev.server.web.component.tabbable.Tab;
import io.onedev.server.web.component.tabbable.Tabbable;
import io.onedev.server.web.component.user.twofactorauthentication.TwoFactorAuthenticationChallengePanel;
import io.onedev.server.web.editable.BeanContext;
import io.onedev.server.web.page.HomePage;
import io.onedev.server.web.page.simple.SimplePage;

public class SsoProcessPage extends SimplePage {

	public static final String MOUNT_PATH = "~sso";
		
	public static final String STAGE_INITIATE = "initiate";
	
	public static final String STAGE_CALLBACK = "callback";
	
	private static final String PARAM_PROVIDER = "provider";
	
	private static final String PARAM_STAGE = "stage";
	
	private static final String SESSION_ATTR_REDIRECT_URL = "redirectUrl";
	
	/** Session attribute to indicate linking mode - contains the user ID to link to */
	public static final String SESSION_ATTR_LINK_MODE = "ssoLinkUserId";

	private static final Logger logger = LoggerFactory.getLogger(SsoProcessPage.class);

	@Inject
	private SsoAccountService ssoAccountService;

	@Inject
	private UserService userService;

	@Inject
	private EmailAddressService emailAddressService;

	@Inject
	private SettingService settingService;

	@Inject
	private MembershipService membershipService;

	@Inject
	private SshKeyService sshKeyService;

	@Inject
	private AuthenticatingService authenticatingService;

	@Inject
	private TransactionService transactionService;

	private final IModel<SsoProvider> providerModel;
	
	private final String stage;

	private final SsoAuthenticated authenticated;
	
	public SsoProcessPage(PageParameters params) {
		super(params);

		// Upstream redirects existing logins, but the fork also uses this route to link wallets.
		if (getLoginUser() != null && !SsoAccountHelper.isLinkRequest(getLoginUser(),
				(Long) getSession().getAttribute(SESSION_ATTR_LINK_MODE))) {
			String redirectUrlAfterLogin = (String) getSession().getAttribute(SESSION_ATTR_REDIRECT_URL);
			if (StringUtils.isNotBlank(redirectUrlAfterLogin))
				throw new RedirectToUrlException(redirectUrlAfterLogin);		
			else
				throw new RestartResponseException(HomePage.class);
		}
		
		stage = params.get(PARAM_STAGE).toString();
		
		try {
			String providerName = params.get(PARAM_PROVIDER).toString();

			providerModel = new LoadableDetachableModel<SsoProvider>() {
				@Override
				protected SsoProvider load() {
					return OneDev.getInstance(SsoProviderService.class).find(providerName);
				}
			};
			
			if (getProvider() == null) 
				throw new AuthenticationException(_T("Unable to find SSO provider: ") + providerName);
			
			if (stage.equals(STAGE_INITIATE)) {
				if (getLoginUser() == null)
					RestartResponseAtInterceptPageException.replaceSessionPreservingOriginalDestination();
				String redirectUrlAfterLogin;
				Url url = RestartResponseAtInterceptPageException.getOriginalUrl();
				if (url != null && url.toString().length() != 0) 
					redirectUrlAfterLogin = url.toString();
				else 
					redirectUrlAfterLogin = RequestCycle.get().urlFor(HomePage.class, new PageParameters()).toString(); 
				Session.get().bind();
				Session.get().setAttribute(SESSION_ATTR_REDIRECT_URL, redirectUrlAfterLogin);
				throw new RedirectToUrlException(getProvider().getConnector().buildAuthUrl(providerName));
			} else {
				authenticated = getProvider().getConnector().handleAuthResponse(providerName);
				
				// Check if this is a link mode request (user is already logged in and wants to link account)
				Long linkUserId = (Long) Session.get().getAttribute(SESSION_ATTR_LINK_MODE);
				if (linkUserId != null) {
					final Long resolvedLinkUserId = linkUserId;
					Session.get().setAttribute(SESSION_ATTR_LINK_MODE, null); // Clear the flag
					
					transactionService.run(() -> {
						if (!SsoAccountHelper.isLinkRequest(SecurityUtils.getAuthUser(), resolvedLinkUserId))
							throw new AuthenticationException(_T("Please sign in again before linking an SSO account"));
						User userToLink = userService.load(resolvedLinkUserId);
						
						// Check if this SSO subject is already linked to another account
						var existingSsoAccount = ssoAccountService.find(getProvider(), authenticated.getSubject());
						if (existingSsoAccount != null) {
							if (existingSsoAccount.getUser().getId().equals(resolvedLinkUserId)) {
								return;
							} else {
								throw new AuthenticationException(_T("This SSO account is already linked to another user"));
							}
						}
						
						// Create the SSO account link
						SsoAccount ssoAccount = new SsoAccount();
						ssoAccount.setUser(userToLink);
						ssoAccount.setProvider(getProvider());
						ssoAccount.setSubject(authenticated.getSubject());
						ssoAccountService.create(ssoAccount);
					});
					
					// Redirect back to My SSO Accounts page
					Session.get().success(_T("SSO account linked successfully"));
					throw new RestartResponseException(io.onedev.server.web.page.my.ssoaccounts.MySsoAccountsPage.class);
				}
				
				var aUser = transactionService.call(() -> {					
					var ssoAccount = ssoAccountService.find(getProvider(), authenticated.getSubject());
					if (ssoAccount != null) {
						var user = ssoAccount.getUser();
						if (user.getType() != ORDINARY || user.isDisabled()) {
							ssoAccountService.delete(ssoAccount);
						} else {
							if (SsoAccountHelper.canReconcileEmail(getProvider().getConnector(), authenticated.getEmail())) {
								var emailAddress = emailAddressService.findByValue(authenticated.getEmail());
								if (emailAddress == null) {
									emailAddress = new EmailAddress();
									emailAddress.setValue(authenticated.getEmail());
									emailAddress.setVerificationCode(null);
									user.addEmailAddress(emailAddress);
									emailAddressService.create(emailAddress);
								} else if (emailAddress.getOwner().equals(user)) {
									emailAddress.setVerificationCode(null);
									emailAddressService.update(emailAddress);
								} else if (!emailAddress.isVerified()) {
									emailAddress.setVerificationCode(null);
									user.addEmailAddress(emailAddress);
									emailAddressService.update(emailAddress);
								} else {
									throw new AuthenticationException(MessageFormat.format(_T("Email address \"{0}\" used by account \"{1}\""), authenticated.getEmail(), emailAddress.getOwner().getName()));
								}
							}
							syncGroupsAndSshKeys(user, false);
							return user;
						}
					} 
					if (authenticated.getEmail() != null) {
						var emailAddress = emailAddressService.findByValue(authenticated.getEmail());
						if (emailAddress != null) {
							// A removed wallet link must not be recreated from its retained placeholder.
							if (!SsoAccountHelper.canReconcileEmail(getProvider().getConnector(), authenticated.getEmail()))
								throw new AuthenticationException("This wallet is not linked. Sign in to your account and link it explicitly.");
							var user = emailAddress.getOwner();
							if (emailAddress.isVerified()) {
								if (user.getType() != ORDINARY) {
									emailAddressService.delete(emailAddress);
								} else if (user.isDisabled()) {
									throw new AuthenticationException(MessageFormat.format(_T("Email address \"{0}\" used by disabled account \"{1}\""), authenticated.getEmail(), user.getName()));
								} else {
									ssoAccount = new SsoAccount();
									ssoAccount.setUser(user);
									ssoAccount.setProvider(getProvider());
									ssoAccount.setSubject(authenticated.getSubject());
									ssoAccountService.create(ssoAccount);

									syncGroupsAndSshKeys(user, false);
									return user;
								}
							} else {
								emailAddressService.delete(emailAddress);
							}
						} 
					}
					return null;
				});
				if (aUser != null) 
					afterLogin(aUser);
			}
		} catch (AuthenticationException e) {
			throw new RestartResponseException(new LoginPage(e.getMessage()));
		} catch (Exception e) {
			var parseException = ExceptionUtils.find(e, ParseException.class);
			if (parseException != null) {
				// This will happen if user refreshes the page and some Idp return a response
				// with 200 status code but indicate errors in response body, which will 
				// result in ParseException. In this case, we logger the error and simply 
				// restart the login process
				logger.error("Error parsing OIDC response", e);
				throw new RestartResponseException(LoginPage.class);
			} else {
				throw e;
			}
		}
	}	

	private void syncGroupsAndSshKeys(User user, boolean forNewUser) {
		var groupNames = authenticated.getGroupNames();
		if (forNewUser && groupNames == null) 
			groupNames = new HashSet<String>();
		if (groupNames != null) {
			if (getProvider().getDefaultGroup() != null)
				groupNames.add(getProvider().getDefaultGroup().getName());
			if (settingService.getSecuritySetting().getDefaultGroupName() != null)
				groupNames.add(settingService.getSecuritySetting().getDefaultGroupName());
			membershipService.syncMemberships(user, groupNames);
		}
		
		if (authenticated.getSshKeys() != null)
			sshKeyService.syncSshKeys(user, authenticated.getSshKeys());									
	}

	private void afterLogin(User user) {		
		String redirectUrlAfterLogin = (String) getSession().getAttribute(SESSION_ATTR_REDIRECT_URL);
		if (StringUtils.isBlank(redirectUrlAfterLogin))
			throw new AuthenticationException(_T("Unsolicited OIDC authentication response"));
		getSession().removeAttribute(SESSION_ATTR_REDIRECT_URL);

		if (RequestCycle.get() != null
				&& RequestCycle.get().getRequest().getContainerRequest() instanceof HttpServletRequest servletRequest
				&& servletRequest.getSession(false) != null) {
			servletRequest.changeSessionId();
		}

		SecurityUtils.getSubject().runAs(user.getPrincipals());
		WebSession.get().setSsoLogoutUrl(
				getProvider().getConnector().buildLogoutUrl(getProvider().getName()));

		throw new RedirectToUrlException(redirectUrlAfterLogin);	
	}

	private SsoProvider getProvider() {
		return providerModel.getObject();
	}

	@Override
	protected void onInitialize() {
		super.onInitialize();

		List<Tab> tabs = new ArrayList<>();
					
		var createNewUserTab = new ActionTab(Model.of(_T("Create New User"))) {
			@Override
			protected void onSelect(Component tabLink) {
				var createNewUserPanel = newCreateNewUserPanel("tabContent");
				getPage().replace(createNewUserPanel);
			}
		};
		tabs.add(createNewUserTab);

		if (canLinkExistingUserWithPassword()) {
			var linkExistingUserTab = new ActionTab(Model.of(_T("Link Existing User"))) {
				@Override
				protected void onSelect(Component tabLink) {
					var linkExistingUserPanel = newLinkExistingUserPanel("tabContent");
					getPage().replace(linkExistingUserPanel);
				}
			};
			tabs.add(linkExistingUserTab);
		}

		var tabbable = new Tabbable("tabs", tabs);
		tabbable.setVisible(tabs.size() > 1);
		add(tabbable);
		add(newCreateNewUserPanel("tabContent"));
	}

	static boolean canLinkExistingUserWithPassword(
			SsoProvider provider,
			boolean walletPasswordAuthDisabled,
			boolean internalLoginDisabled) {
		return provider != null
				&& !provider.getConnector().isWalletConnector()
				&& !walletPasswordAuthDisabled
				&& !internalLoginDisabled;
	}

	private boolean canLinkExistingUserWithPassword() {
		boolean internalLoginDisabled = settingService != null
				&& settingService.getSecuritySetting() != null
				&& settingService.getSecuritySetting().isDisableInternalLogin();
		return canLinkExistingUserWithPassword(
				getProvider(),
				SsoAccountHelper.isPasswordAuthenticationDisabled(),
				internalLoginDisabled);
	}

	static String suggestAvailableUserName(String preferredName, UserService userService) {
		if (StringUtils.isBlank(preferredName))
			return preferredName;
		String normalized = UserNameValidator.normalizeUserName(preferredName);
		if (userService == null)
			return normalized;
		String candidate = normalized;
		int suffix = 2;
		while (userService.findByName(candidate) != null) {
			candidate = normalized + suffix++;
		}
		return candidate;
	}

	private Component newCreateNewUserPanel(String componentId) {
		var bean = new SignUpBean();
		bean.setName(suggestAvailableUserName(authenticated.getUserName(), userService));
		bean.setFullName(authenticated.getFullName());
		var excludedProperties = new HashSet<String>();
		excludedProperties.add(User.PROP_TYPE);
		excludedProperties.add(User.PROP_NOTIFY_OWN_EVENTS);
		excludedProperties.add(User.PROP_PASSWORD);
		if (authenticated.getEmail() != null)
			excludedProperties.add(SignUpBean.PROP_EMAIL_ADDRESS);
		var editor = BeanContext.edit("editor", bean, excludedProperties, true);
		var form = new Form<Void>("form") {
			@Override
			protected void onSubmit() {
				super.onSubmit();
				User userWithSameName = userService.findByName(bean.getName());
				if (userWithSameName != null) {
					editor.error(new Path(new PathNode.Named(User.PROP_NAME)),
							_T("Login name already used by another account"));
				} 

				if (authenticated.getEmail() == null && emailAddressService.findByValue(bean.getEmailAddress()) != null) {
					editor.error(new Path(new PathNode.Named(SignUpBean.PROP_EMAIL_ADDRESS)),
							_T("Email address already used by another user"));
				}
				if (editor.isValid()) {					
					var aUser = transactionService.call(() -> {
						User user = new User();
						user.setName(bean.getName());
						user.setFullName(bean.getFullName());
						
						EmailAddress emailAddress = new EmailAddress();
						if (authenticated.getEmail() != null) {
							emailAddress.setValue(authenticated.getEmail());
							emailAddress.setVerificationCode(null);
						} else {
							emailAddress.setValue(bean.getEmailAddress());
						}
						emailAddress.setPrimary(true);
						emailAddress.setOwner(user);

						var ssoAccount = new SsoAccount();
						ssoAccount.setUser(user);
						ssoAccount.setProvider(getProvider());
						ssoAccount.setSubject(authenticated.getSubject());
	
						userService.create(user);
						emailAddressService.create(emailAddress);
						ssoAccountService.create(ssoAccount);
						
						syncGroupsAndSshKeys(user, true);
						return user;
					});
					afterLogin(aUser);
				}

			}
		};
		form.add(editor);
		form.add(new Link<Void>("cancel") {
			@Override
			public void onClick() {
				setResponsePage(LoginPage.class);
			}
		});

		var fragment = new Fragment(componentId, "tabContentFrag", this);
		fragment.add(form);
		return fragment;
	}

	private Component newLinkExistingUserPanel(String componentId) {
		var bean = new LinkUserBean();
		var editor = BeanContext.edit("editor", bean);
		var form = new Form<Void>("form") {
			@Override
			protected void onSubmit() {
				super.onSubmit();

				try {
					var token = new UsernamePasswordToken(bean.getUserName(), bean.getPassword());
					var user = (User) authenticatingService.getAuthenticationInfo(token);
					if (user.isEnforce2FA()) {
						SsoProcessPage.this.get("tabs").setVisible(false);
						SsoProcessPage.this.replace(new TwoFactorAuthenticationChallengePanel(componentId,
								user.getId(), SsoProcessPage.this::linkAccount));
					} else {
						linkAccount(user);
					}
				} catch (IncorrectCredentialsException | UnknownAccountException | DisabledAccountException e) {
					editor.error(new Path(new PathNode.Named("password")), _T(SecurityUtils.AUTHENTICATION_FAILED_MESSAGE));
				} catch (AuthenticationException e) {
					editor.error(new Path(new PathNode.Named("password")), e.getMessage());
				}
			}
		};
		form.add(editor);

		form.add(new Link<Void>("cancel") {
			@Override
			public void onClick() {
				setResponsePage(LoginPage.class);
			}
		});

		var fragment = new Fragment(componentId, "tabContentFrag", this);
		fragment.add(form);
		return fragment;
	}

	private void linkAccount(User user) {
		transactionService.run(() -> {
			if (SsoAccountHelper.canReconcileEmail(getProvider().getConnector(), authenticated.getEmail())) {
				var emailAddress = new EmailAddress();
				emailAddress.setValue(authenticated.getEmail());
				emailAddress.setVerificationCode(null);
				user.addEmailAddress(emailAddress);
				emailAddressService.create(emailAddress);
			}
			var ssoAccount = new SsoAccount();
			ssoAccount.setUser(user);
			ssoAccount.setProvider(getProvider());
			ssoAccount.setSubject(authenticated.getSubject());
			ssoAccountService.create(ssoAccount);

			syncGroupsAndSshKeys(user, true);
		});
		afterLogin(user);
	}

	@Override
	protected void onDetach() {
		providerModel.detach();
		super.onDetach();
	}
			
	public static PageParameters paramsOf(String stage, String providerName) {
		PageParameters params = new PageParameters();
		params.add(PARAM_STAGE, stage);
		params.add(PARAM_PROVIDER, providerName);
		return params;
	}

	@Override
	protected String getTitle() {
		return _T("Single Sign-On");
	}

	@Override
	protected String getSubTitle() {
		return get("tabContent") instanceof TwoFactorAuthenticationChallengePanel challenge
				? challenge.getPrompt() : _T("Connect with your SSO account");
	}
	
}
