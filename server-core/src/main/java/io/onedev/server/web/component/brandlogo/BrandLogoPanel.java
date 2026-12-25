package io.onedev.server.web.component.brandlogo;

import java.io.File;
import java.io.Serializable;

import org.apache.wicket.markup.html.image.ExternalImage;
import org.apache.wicket.markup.html.panel.Panel;
import org.apache.wicket.model.LoadableDetachableModel;
import org.jspecify.annotations.Nullable;

import io.onedev.server.OneDev;
import io.onedev.server.web.page.base.BasePage;
import io.onedev.server.web.util.BrandingUtils;

public class BrandLogoPanel extends Panel {
	
	private final Boolean darkMode;
	
	public BrandLogoPanel(String id, @Nullable Boolean darkMode) {
		super(id);
		this.darkMode = darkMode;
	}

	public BrandLogoPanel(String id) {
		this(id, null);
	}
	
	private File getCustomSvgLogoFile(boolean dark) {
		return new File(OneDev.getAssetsDir(), dark ? "logo-dark.svg" : "logo.svg");
	}
	
	private boolean isDarkMode() {
		if (darkMode != null)
			return darkMode;
		else
			return ((BasePage) getPage()).isDarkMode();
	}
	
	@Override
	protected void onInitialize() {
		super.onInitialize();
		
		add(new ExternalImage("logo", new LoadableDetachableModel<>() {
			@Override
			protected Serializable load() {
				boolean dark = isDarkMode();
				File svgFile = getCustomSvgLogoFile(dark);
				if (svgFile.exists())
					return "/" + svgFile.getName() + "?v=" + svgFile.lastModified();
				return BrandingUtils.getLogoUrl(dark);
			}

		}));

		setRenderBodyOnly(true);
	}

}
