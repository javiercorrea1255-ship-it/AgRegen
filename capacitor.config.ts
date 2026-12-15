import type { CapacitorConfig } from "@capacitor/cli";

// App Android de AgRegen.
// La interfaz va empaquetada dentro del APK (dist/public) y todos los datos se
// leen y escriben en https://ag-regen.com mediante HTTP nativo, con la misma
// cuenta y sesión que la plataforma web.
const config: CapacitorConfig = {
  appId: "com.agregen.app",
  appName: "AgRegen",
  webDir: "dist/public",
  android: {
    allowMixedContent: false,
  },
  server: {
    androidScheme: "https",
  },
  plugins: {
    CapacitorHttp: { enabled: true },
    CapacitorCookies: { enabled: true },
    SplashScreen: {
      launchShowDuration: 1200,
      backgroundColor: "#1f5130",
      showSpinner: false,
    },
  },
};

export default config;
