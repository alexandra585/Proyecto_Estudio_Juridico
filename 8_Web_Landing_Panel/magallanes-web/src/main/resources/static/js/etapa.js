// =====================================================================
// EXTRA (archivo nuevo) · Botón «Avanzar a la siguiente etapa» en Escritos y resoluciones (T3).
// No cambia nada de t3.js: solo usa sus funciones (caso, cargarFicha) y las de comun.js (api, postJSON).
// Servidor: etapa/EtapaController.java → UPDATE caso_etapa (cierra la actual) + INSERT (abre la siguiente), en una transacción.
// =====================================================================
(function () {
  const ficha = document.getElementById("ficha");
  if (!ficha) return;
  const caja = document.createElement("div");
  caja.className = "tarjeta";
  caja.style.cssText = "display:flex;align-items:center;gap:14px;flex-wrap:wrap";
  caja.innerHTML = `<button class="btn" type="button" id="btn-etapa">Avanzar a la siguiente etapa</button>
    <span id="etapa-txt" style="color:var(--muted);font-size:14px"></span>
    <div class="alerta" id="a-etapa" style="flex-basis:100%;margin-top:4px"></div>`;
  ficha.insertAdjacentElement("afterend", caja);

  async function refrescar() {
    const t = document.getElementById("etapa-txt"), b = document.getElementById("btn-etapa");
    if (!caso()) { t.textContent = ""; b.disabled = true; return; }
    try {
      const e = await api(`../api/panel/t3/etapa-caso/${caso()}`);
      b.disabled = !e.siguiente;
      t.innerHTML = e.actual ? `Etapa actual: <b>${esc(e.actual)}</b>` + (e.siguiente ? ` → siguiente: <b>${esc(e.siguiente)}</b>` : " · es la última antes del cierre") : "El caso no tiene una etapa abierta.";
    } catch (err) { t.textContent = err.message; b.disabled = true; }
  }

  document.getElementById("btn-etapa").addEventListener("click", async () => {
    const b = document.getElementById("btn-etapa"), a = document.getElementById("a-etapa");
    b.disabled = true; a.className = "alerta";
    try {
      const r = await postJSON(`../api/panel/t3/etapa-caso/${caso()}/avanzar`, {});
      a.className = "alerta ok"; a.textContent = "✔ " + r.mensaje;
      await cargarFicha();
    } catch (err) { mostrarError(a, err); }
    await refrescar();
  });

  document.getElementById("caso").addEventListener("change", () => { document.getElementById("a-etapa").className = "alerta"; refrescar(); });
  setTimeout(refrescar, 1200);   // al abrir la pantalla, cuando t3.js ya eligió el primer caso
})();
