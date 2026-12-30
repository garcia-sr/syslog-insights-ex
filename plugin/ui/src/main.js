import App from './App.vue'
import './style.css'

// The OpenNMS UI mounts window[extensionId] as this plugin's page.
// Must equal SyslogInsightsUiExtension.EXTENSION_ID on the Java side.
window.syslogInsightsEx = App
