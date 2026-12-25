package io.onedev.server.security;

import io.onedev.server.OneDev;
import io.onedev.server.crypto.CryptoService;
import io.onedev.server.model.support.administration.sso.SsoAccountHelper;
import io.onedev.server.service.SettingService;
import io.onedev.server.service.SsoProviderService;
import org.apache.shiro.subject.PrincipalCollection;
import org.apache.shiro.web.mgt.CookieRememberMeManager;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;

@Singleton
public class DefaultRememberMeManager extends CookieRememberMeManager {

	@Inject
	private CryptoService cryptoService;

	@Inject
	private SettingService settingService;

	@Override
	public byte[] getEncryptionCipherKey() {
		return cryptoService.getCipherKey();
	}

	@Override
	public byte[] getDecryptionCipherKey() {
		return cryptoService.getCipherKey();
	}

	private boolean isRememberedPasswordAllowed() {
		if (SsoAccountHelper.isPasswordAuthenticationDisabled())
			return false;
		var effectiveSettingService = settingService != null
				? settingService
				: OneDev.getInstance(SettingService.class);
		var ssoProviderService = OneDev.getInstance(SsoProviderService.class);
		if (effectiveSettingService != null
				&& effectiveSettingService.getSecuritySetting().isDisableInternalLogin()
				&& ssoProviderService != null
				&& !ssoProviderService.query().isEmpty()) {
			return false;
		}
		return true;
	}

	@Override
	protected PrincipalCollection checkExpiration(RememberedIdentity identity) {
		if (identity == null || !isRememberedPasswordAllowed())
			return null;
		return super.checkExpiration(identity);
	}

	@Override
	protected RememberedIdentity deserialize(byte[] serializedIdentity) {
		if (!isRememberedPasswordAllowed())
			return null;
		RememberedIdentity identity = super.deserialize(serializedIdentity);
		PrincipalCollection principals = identity != null ? identity.principals() : null;
		if (principals != null && principals.getPrimaryPrincipal() instanceof String) {
			if (SecurityUtils.getAuthUser((String) principals.getPrimaryPrincipal()) != null)
				return identity;
			else
				return null;
		} else {
			return null;
		}
	}

}
