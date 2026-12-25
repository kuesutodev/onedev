package io.onedev.server.model.support.administration.sso;

import java.io.Serial;
import java.io.Serializable;
import java.net.URI;
import java.net.URISyntaxException;

import io.onedev.server.OneDev;
import io.onedev.server.annotation.Editable;
import io.onedev.server.service.SettingService;
import io.onedev.server.web.page.security.SsoProcessPage;
import org.jspecify.annotations.Nullable;

@Editable
public abstract class SsoConnector implements Serializable {
	
	@Serial
	private static final long serialVersionUID = 1L;

	public boolean isWalletConnector() {
		return false;
	}

	public boolean isPasswordAuthenticationDisabled() {
		return false;
	}

	/** Offline recovery hook for the fork's wallet-only password policy. */
	public void enablePasswordAuthentication() {
	}

	/** Fork connector validation, including service/API writes which do not use the Wicket editor. */
	public void validateConfiguration() {
	}

	/** Whether this connector's current access-control rules permit the given linked subject. */
	public boolean isSubjectPermitted(String subject) {
		return true;
	}

	public abstract String getButtonImageUrl();
	
	public final URI getCallbackUri(String providerName) {
		String serverUrl = OneDev.getInstance(SettingService.class).getSystemSetting().getServerUrl();
		try {
			return new URI(serverUrl + "/" + SsoProcessPage.MOUNT_PATH + "/" 
					+ SsoProcessPage.STAGE_CALLBACK + "/" + providerName);
		} catch (URISyntaxException e) {
			throw new RuntimeException(e);
		}	
	}
	
	public abstract SsoAuthenticated handleAuthResponse(String providerName);
	
	public abstract String buildAuthUrl(String providerName);

	@Nullable
	public String buildLogoutUrl(String providerName) {
		return null;
	}

}
