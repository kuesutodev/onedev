package io.onedev.server.model.support.administration.sso;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import io.onedev.server.model.User;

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
}
