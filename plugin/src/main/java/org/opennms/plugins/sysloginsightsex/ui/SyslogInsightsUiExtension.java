package org.opennms.plugins.sysloginsightsex.ui;

import org.opennms.integration.api.v1.ui.UIExtension;

/**
 * Adds "Syslog Insights Ex" to the Plugins menu of the OpenNMS web UI.
 *
 * <p>The UI fetches {@code <resourceRootPath>/<moduleFileName>} and {@code <resourceRootPath>/style.css}
 * from this bundle, runs the script, and mounts {@code window[extensionId]} as a Vue component. The file
 * name must contain {@code .es} because the UI's loader parses it with {@code /^(.*?)\.es/}.</p>
 */
public class SyslogInsightsUiExtension implements UIExtension {

    public static final String EXTENSION_ID = "syslogInsightsEx";

    @Override
    public String getExtensionId() {
        return EXTENSION_ID;
    }

    @Override
    public String getMenuEntry() {
        return "Syslog Insights Ex";
    }

    @Override
    public String getResourceRootPath() {
        return "ui-ext";
    }

    @Override
    public String getModuleFileName() {
        return "syslog-insights-ex.es.js";
    }

    @Override
    public Class<? extends UIExtension> getExtensionClass() {
        return SyslogInsightsUiExtension.class;
    }
}
