(() => {
  const CONFIG = {
    versionUrl: "/version.json",
    checkIntervalMs: 5 * 60 * 1000, // Revisa cada 5 minutos
    storageVersionKey: "iris_web_installed_version",
    storagePendingNotesKey: "iris_web_pending_release_notes",
  };

  let isModalOpen = false;
  let lastNotifiedVersion = null;

  const BADGE_LABELS = {
    nuevo: { text: "NUEVO", bg: "rgba(139, 92, 246, 0.22)", color: "#C4B5FD", border: "rgba(139, 92, 246, 0.45)" },
    mejora: { text: "MEJORA", bg: "rgba(56, 189, 248, 0.18)", color: "#7DD3FC", border: "rgba(56, 189, 248, 0.4)" },
    fix: { text: "CORRECCIÓN", bg: "rgba(52, 211, 153, 0.18)", color: "#6EE7B7", border: "rgba(52, 211, 153, 0.4)" },
  };

  function injectStyles() {
    if (document.getElementById("iris-updater-styles")) return;
    const style = document.createElement("style");
    style.id = "iris-updater-styles";
    style.textContent = `
      .iris-upd-backdrop {
        position: fixed;
        inset: 0;
        background: rgba(5, 8, 22, 0.72);
        backdrop-filter: blur(8px);
        -webkit-backdrop-filter: blur(8px);
        display: flex;
        align-items: center;
        justify-content: center;
        padding: 20px;
        z-index: 99999;
        animation: irisUpdFadeIn 0.22s ease-out;
        font-family: 'Roboto', system-ui, -apple-system, sans-serif;
      }
      .iris-upd-card {
        width: 100%;
        max-width: 420px;
        background: linear-gradient(165deg, #131836 0%, #0B0F26 100%);
        border: 1px solid rgba(167, 139, 250, 0.32);
        border-radius: 24px;
        padding: 24px;
        color: #F4F0FF;
        box-shadow: 0 24px 60px rgba(0, 0, 0, 0.65), 0 0 32px rgba(139, 92, 246, 0.18);
        animation: irisUpdSlideUp 0.26s cubic-bezier(0.16, 1, 0.3, 1);
      }
      .iris-upd-header {
        display: flex;
        align-items: center;
        justify-content: space-between;
        gap: 12px;
        margin-bottom: 10px;
      }
      .iris-upd-pill {
        display: inline-flex;
        align-items: center;
        gap: 6px;
        font-size: 12px;
        font-weight: 700;
        letter-spacing: 0.4px;
        padding: 4px 10px;
        border-radius: 999px;
        background: rgba(139, 92, 246, 0.2);
        border: 1px solid rgba(167, 139, 250, 0.4);
        color: #DDD6FE;
      }
      .iris-upd-title {
        margin: 6px 0 6px;
        font-size: 20px;
        font-weight: 700;
        color: #FFFFFF;
      }
      .iris-upd-subtitle {
        margin: 0 0 16px;
        font-size: 14px;
        line-height: 1.45;
        color: #B4A9D1;
      }
      .iris-upd-list {
        list-style: none;
        padding: 0;
        margin: 0 0 20px;
        max-height: 220px;
        overflow-y: auto;
        display: flex;
        flex-direction: column;
        gap: 10px;
      }
      .iris-upd-item {
        display: flex;
        align-items: flex-start;
        gap: 10px;
        background: rgba(255, 255, 255, 0.03);
        border: 1px solid rgba(255, 255, 255, 0.06);
        border-radius: 14px;
        padding: 10px 12px;
        font-size: 13.5px;
        line-height: 1.4;
        color: #E9E4F5;
      }
      .iris-upd-tag {
        flex-shrink: 0;
        font-size: 10px;
        font-weight: 700;
        padding: 3px 7px;
        border-radius: 6px;
        margin-top: 1px;
      }
      .iris-upd-actions {
        display: flex;
        gap: 10px;
        justify-content: flex-end;
      }
      .iris-upd-btn {
        border: none;
        border-radius: 14px;
        padding: 11px 18px;
        font-size: 14px;
        font-weight: 600;
        cursor: pointer;
        transition: transform 0.15s ease, opacity 0.15s ease;
      }
      .iris-upd-btn:active {
        transform: scale(0.97);
      }
      .iris-upd-btn-secondary {
        background: rgba(255, 255, 255, 0.07);
        color: #C7BFE0;
      }
      .iris-upd-btn-primary {
        background: linear-gradient(135deg, #A78BFA 0%, #7C3AED 100%);
        color: #FFFFFF;
        box-shadow: 0 6px 20px rgba(124, 58, 237, 0.4);
      }
      @keyframes irisUpdFadeIn {
        from { opacity: 0; }
        to { opacity: 1; }
      }
      @keyframes irisUpdSlideUp {
        from { opacity: 0; transform: translateY(16px) scale(0.97); }
        to { opacity: 1; transform: translateY(0) scale(1); }
      }
    `;
    document.head.appendChild(style);
  }

  function renderFloatingModal({ mode, release }) {
    if (isModalOpen) return;
    isModalOpen = true;
    injectStyles();

    const isAvailableMode = mode === "available";
    const backdrop = document.createElement("div");
    backdrop.className = "iris-upd-backdrop";
    backdrop.setAttribute("role", "dialog");
    backdrop.setAttribute("aria-modal", "true");
    backdrop.setAttribute("aria-labelledby", "iris-upd-modal-title");

    const changesHtml = (release.changes || [])
      .map((item) => {
        const badge = BADGE_LABELS[item.type] || BADGE_LABELS.mejora;
        return `
          <li class="iris-upd-item">
            <span class="iris-upd-tag" style="background:${badge.bg};color:${badge.color};border:1px solid ${badge.border};">
              ${badge.text}
            </span>
            <span>${escapeHtml(item.text)}</span>
          </li>
        `;
      })
      .join("");

    backdrop.innerHTML = `
      <div class="iris-upd-card">
        <div class="iris-upd-header">
          <span class="iris-upd-pill">✨ Versión ${escapeHtml(release.version)}</span>
          ${release.date ? `<span style="font-size:12px;color:#8E82B0;">${escapeHtml(release.date)}</span>` : ""}
        </div>
        <h3 id="iris-upd-modal-title" class="iris-upd-title">
          ${isAvailableMode ? "Nueva actualización disponible" : escapeHtml(release.title || "¡Iris se ha actualizado!")}
        </h3>
        <p class="iris-upd-subtitle">
          ${
            isAvailableMode
              ? "Hay una versión más reciente lista para aplicar. Esto es lo que incluye:"
              : "Ya estás usando la última versión. Esto es lo nuevo que puedes esperar:"
          }
        </p>
        <ul class="iris-upd-list">${changesHtml}</ul>
        <div class="iris-upd-actions">
          ${
            isAvailableMode && !release.mandatory
              ? `<button type="button" class="iris-upd-btn iris-upd-btn-secondary" id="iris-upd-later">Más tarde</button>`
              : ""
          }
          <button type="button" class="iris-upd-btn iris-upd-btn-primary" id="iris-upd-confirm">
            ${isAvailableMode ? "Actualizar ahora" : "Entendido"}
          </button>
        </div>
      </div>
    `;

    const closeModal = () => {
      backdrop.remove();
      isModalOpen = false;
    };

    backdrop.querySelector("#iris-upd-confirm").addEventListener("click", () => {
      if (isAvailableMode) {
        applyUpdate(release);
      } else {
        closeModal();
      }
    });

    const laterBtn = backdrop.querySelector("#iris-upd-later");
    if (laterBtn) {
      laterBtn.addEventListener("click", closeModal);
    }

    document.body.appendChild(backdrop);
  }

  async function applyUpdate(release) {
    try {
      localStorage.setItem(CONFIG.storageVersionKey, release.version);
      localStorage.setItem(CONFIG.storagePendingNotesKey, JSON.stringify(release));

      // Limpiar cachés del navegador / Service Worker si existen
      if ("caches" in window) {
        const cacheNames = await caches.keys();
        await Promise.all(cacheNames.map((name) => caches.delete(name)));
      }
      if ("serviceWorker" in navigator) {
        const registrations = await navigator.serviceWorker.getRegistrations();
        await Promise.all(registrations.map((reg) => reg.update()));
      }
    } catch (err) {
      console.warn("[Iris Updater] Error limpiando caché:", err);
    } finally {
      window.location.reload();
    }
  }

  async function checkForUpdates() {
    try {
      const response = await fetch(`${CONFIG.versionUrl}?t=${Date.now()}`, {
        cache: "no-store",
        headers: { "Cache-Control": "no-cache" },
      });
      if (!response.ok) return;

      const remoteRelease = await response.json();
      if (!remoteRelease || !remoteRelease.version) return;

      const installedVersion = localStorage.getItem(CONFIG.storageVersionKey);

      // Primera visita del usuario: guardamos la versión actual como base
      if (!installedVersion) {
        localStorage.setItem(CONFIG.storageVersionKey, remoteRelease.version);
        return;
      }

      // Si hay una versión distinta y aún no le avisamos en esta sesión
      if (installedVersion !== remoteRelease.version && lastNotifiedVersion !== remoteRelease.version) {
        lastNotifiedVersion = remoteRelease.version;
        renderFloatingModal({ mode: "available", release: remoteRelease });
      }
    } catch (err) {
      // Fallo silencioso si el usuario está sin conexión
    }
  }

  function showPostUpdateNotesIfAny() {
    try {
      const raw = localStorage.getItem(CONFIG.storagePendingNotesKey);
      if (!raw) return;
      localStorage.removeItem(CONFIG.storagePendingNotesKey);
      const release = JSON.parse(raw);
      renderFloatingModal({ mode: "updated", release });
    } catch (_) {
      localStorage.removeItem(CONFIG.storagePendingNotesKey);
    }
  }

  function escapeHtml(str) {
    return String(str)
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");
  }

  function init() {
    showPostUpdateNotesIfAny();
    checkForUpdates();

    // Revisar cuando el usuario regresa a la pestaña o app
    document.addEventListener("visibilitychange", () => {
      if (document.visibilityState === "visible") {
        checkForUpdates();
      }
    });

    // Revisión periódica en segundo plano
    setInterval(checkForUpdates, CONFIG.checkIntervalMs);
  }

  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", init);
  } else {
    init();
  }
})();
