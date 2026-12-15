/**
 * Ajustes para la app Android (Capacitor).
 *
 * En la app, la interfaz se sirve desde el propio APK (https://localhost) y los
 * datos viven en https://ag-regen.com. Este módulo:
 *  - reescribe las rutas relativas (/api, /uploads, ...) hacia ag-regen.com,
 *    tanto en fetch como en XMLHttpRequest y en atributos src de imágenes;
 *  - deja que CapacitorHttp haga las peticiones de forma nativa (sin CORS) y
 *    guarde la cookie de sesión en el almacén nativo;
 *  - convierte descargas (KML, GeoTIFF, reportes, evidencias) en archivos que
 *    se guardan en el teléfono y se abren con el menú de compartir.
 *
 * En el navegador no hace nada.
 */
import { Capacitor } from "@capacitor/core";

export const API_ORIGIN: string =
  (import.meta.env.VITE_API_ORIGIN as string | undefined) || "https://ag-regen.com";

export const isNativeApp = (): boolean => Capacitor.isNativePlatform();

const LOCAL_ORIGINS = ["https://localhost", "http://localhost", "capacitor://localhost"];

function toRemote(url: string): string {
  if (!url) return url;
  if (url.startsWith("/") && !url.startsWith("//")) return API_ORIGIN + url;
  for (const o of LOCAL_ORIGINS) {
    if (url.startsWith(o + "/api/") || url.startsWith(o + "/uploads/") || url.startsWith(o + "/data/")) {
      return API_ORIGIN + url.slice(o.length);
    }
  }
  return url;
}

function isRemoteResource(url: string): boolean {
  return /^\/(api|uploads|data|indices)\//.test(url);
}

function isDownloadUrl(url: string): boolean {
  const u = toRemote(url);
  return u.startsWith(API_ORIGIN + "/api/");
}

function blobToBase64(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const r = new FileReader();
    r.onload = () => resolve(String(r.result).split(",")[1] || "");
    r.onerror = () => reject(r.error);
    r.readAsDataURL(blob);
  });
}

function fileNameFrom(res: Response, url: string): string {
  const cd = res.headers.get("content-disposition") || "";
  const m = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(cd);
  if (m) return decodeURIComponent(m[1]).replace(/[^\w.\- ]+/g, "_");
  const ct = res.headers.get("content-type") || "";
  const ext = ct.includes("pdf")
    ? "pdf"
    : ct.includes("html")
      ? "html"
      : ct.includes("kml")
        ? "kml"
        : ct.includes("tiff")
          ? "tif"
          : ct.includes("zip")
            ? "zip"
            : ct.includes("json")
              ? "json"
              : ct.includes("csv")
                ? "csv"
                : ct.includes("audio")
                  ? "m4a"
                  : ct.includes("image/png")
                    ? "png"
                    : ct.includes("image/jpeg")
                      ? "jpg"
                      : "bin";
  const base = url.split("?")[0].split("/").filter(Boolean).slice(-2).join("-") || "agregen";
  return `${base}.${ext}`.replace(/[^\w.\- ]+/g, "_");
}

export async function nativeDownload(url: string): Promise<void> {
  const [{ Filesystem, Directory }, { Share }] = await Promise.all([
    import("@capacitor/filesystem"),
    import("@capacitor/share"),
  ]);
  try {
    const res = await window.fetch(toRemote(url), { credentials: "include" });
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const blob = await res.blob();
    const name = fileNameFrom(res, url);
    const data = await blobToBase64(blob);
    const written = await Filesystem.writeFile({
      path: `descargas/${Date.now()}-${name}`,
      data,
      directory: Directory.Cache,
      recursive: true,
    });
    await Share.share({ title: name, files: [written.uri] });
  } catch (err) {
    console.error("[AgRegen app] descarga fallida", err);
    window.alert("No se pudo descargar el archivo. Revisa tu conexión e inténtalo de nuevo.");
  }
}

export function setupNativeApp(): void {
  if (!isNativeApp()) return;
  document.documentElement.classList.add("native-app");

  // fetch (CapacitorHttp ya lo hace nativo; aquí solo se corrige la URL)
  const origFetch = window.fetch.bind(window);
  window.fetch = (input: RequestInfo | URL, init?: RequestInit) => {
    if (typeof input === "string") return origFetch(toRemote(input), { credentials: "include", ...init });
    if (input instanceof URL) return origFetch(toRemote(input.toString()), { credentials: "include", ...init });
    const remote = toRemote(input.url);
    if (remote !== input.url) return origFetch(new Request(remote, input), init);
    return origFetch(input, init);
  };

  // XMLHttpRequest
  const origOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function (this: XMLHttpRequest, method: string, url: string | URL, ...rest: unknown[]) {
    const u = typeof url === "string" ? toRemote(url) : toRemote(url.toString());
    // @ts-expect-error firma con argumentos opcionales
    return origOpen.call(this, method, u, ...rest);
  } as typeof XMLHttpRequest.prototype.open;

  // Imágenes y overlays servidos por la plataforma
  const origSetAttr = Element.prototype.setAttribute;
  Element.prototype.setAttribute = function (this: Element, name: string, value: string) {
    if ((name === "src" || name === "poster") && typeof value === "string" && isRemoteResource(value)) {
      return origSetAttr.call(this, name, toRemote(value));
    }
    return origSetAttr.call(this, name, value);
  };
  const imgDesc = Object.getOwnPropertyDescriptor(HTMLImageElement.prototype, "src");
  if (imgDesc?.set) {
    Object.defineProperty(HTMLImageElement.prototype, "src", {
      ...imgDesc,
      set(this: HTMLImageElement, v: string) {
        imgDesc.set!.call(this, typeof v === "string" && isRemoteResource(v) ? toRemote(v) : v);
      },
    });
  }

  // Descargas: enlaces y window.open hacia /api
  document.addEventListener(
    "click",
    (ev) => {
      const a = (ev.target as Element | null)?.closest?.("a[href]") as HTMLAnchorElement | null;
      if (!a) return;
      const href = a.getAttribute("href") || "";
      if (isDownloadUrl(href)) {
        ev.preventDefault();
        ev.stopPropagation();
        void nativeDownload(href);
      }
    },
    true,
  );
  const origWindowOpen = window.open.bind(window);
  window.open = (url?: string | URL, target?: string, features?: string) => {
    const s = url ? url.toString() : "";
    if (s && isDownloadUrl(s)) {
      void nativeDownload(s);
      return null;
    }
    return origWindowOpen(url, target, features);
  };

  void import("@capacitor/status-bar")
    .then(({ StatusBar, Style }) => {
      void StatusBar.setStyle({ style: Style.Dark });
      void StatusBar.setBackgroundColor({ color: "#1f5130" });
    })
    .catch(() => undefined);
}
