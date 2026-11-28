// =====================================================================
// EXTRA (archivo nuevo) · Corregir un error sin borrar nada
//   «Consultas y citas» → Agenda: botones Reprogramar / Cancelar en cada cita activa
//   «Contratos y cuotas» → Paso 1: botón Rechazó ✗ junto a «Aceptó ✓»
// No se hace DELETE: solo se cambia el ESTADO (CHECK ck_cita_estado / ck_propuesta_estado).
// Para quitarlo: borrar la línea <script src="../js/correccion.js"> del HTML.
// =====================================================================
(() => {
  const el = (id) => document.getElementById(id);
  const limpio = (t) => String(t ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const HORAS = ["09:00", "10:00", "11:00", "12:00", "14:00", "15:00", "16:00", "17:00"];
  const ACTIVAS = ["PROGRAMADA", "CONFIRMADA", "REPROGRAMADA"];

  async function enviar(url, cuerpo) {
    const r = await fetch(url, { method: "POST", headers: { "Content-Type": "application/json" }, body: cuerpo ? JSON.stringify(cuerpo) : undefined });
    if (r.status === 401) { location.href = "login.html"; throw new Error("Sesión vencida"); }
    const d = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error(d.error || "Error " + r.status);
    return d;
  }

  // Estilos propios (solo para estos botones)
  document.head.insertAdjacentHTML("beforeend", `<style>
    .corr-acc { display: flex; gap: 6px; flex-wrap: wrap; align-items: center; }
    .corr-acc .btn { padding: 5px 9px; font-size: 12px; }
    .corr-rojo { color: var(--rojo, #C62828) !important; border-color: #E8B4B4 !important; }
    .corr-caja { display: flex; gap: 6px; flex-wrap: wrap; align-items: center; font-size: 12px; }
    .corr-caja input, .corr-caja select { padding: 4px 6px; font-size: 12px; width: auto; }
    .corr-msg { margin: 0 0 10px; }
    .corr-caja .btn { padding: 4px 10px; font-size: 12px; }
    .e-CANCELADA { background: #FFEBEE; color: var(--rojo, #C62828); }
    .e-REPROGRAMADA { background: #FFF4D6; color: #8A6100; }
  </style>`);

  function aviso(cont, ok, texto) {
    if (!cont) return;
    cont.innerHTML = `<div class="aviso ${ok ? "verde" : ""} corr-msg" ${ok ? "" : 'style="background:#FFEBEE;color:var(--rojo,#C62828)"'}>${ok ? "✔" : "✖"} ${limpio(texto)}</div>`;
    setTimeout(() => { if (cont.firstChild) cont.innerHTML = ""; }, 7000);
  }

  // Confirmación en la misma fila (sin ventanas emergentes)
  function confirmar(td, pregunta, alAceptar, alCancelar) {
    const antes = td.innerHTML;
    td.innerHTML = `<div class="corr-caja"><b>${limpio(pregunta)}</b>
      <button class="btn btn-sec corr-rojo" type="button" data-si>Sí</button>
      <button class="btn btn-sec" type="button" data-no>No</button></div>`;
    td.querySelector("[data-no]").addEventListener("click", () => { if (alCancelar) alCancelar(); else { td.innerHTML = antes; enlazar(); } });
    td.querySelector("[data-si]").addEventListener("click", (e) => { e.target.disabled = true; e.target.textContent = "…"; alAceptar(); });
  }

  let enlazar = () => {};

  // ------------------------------------------------ Agenda de citas
  const agenda = el("agenda-filas");
  if (agenda) {
    const cajaMsg = document.createElement("div");
    agenda.closest(".tarjeta").before(cajaMsg);
    const fila = agenda.closest("table").querySelector("thead tr");
    if (fila) fila.insertAdjacentHTML("beforeend", "<th>Corregir</th>");

    const recargar = () => (typeof cargarAgenda === "function" ? cargarAgenda() : Promise.resolve());

    const decorar = () => {
      agenda.querySelectorAll("tr").forEach((tr) => {
        if (tr.dataset.corr || tr.querySelector(".vacio")) return;
        tr.dataset.corr = "1";
        const id = Number(tr.cells[0]?.textContent.trim());
        const est = tr.cells[5]?.textContent.trim();
        const td = tr.insertCell();
        if (!id || !ACTIVAS.includes(est)) { td.innerHTML = '<span style="color:var(--gris,#8a94a6)">—</span>'; return; }
        td.innerHTML = `<div class="corr-acc">
          <button class="btn btn-sec" type="button" data-repro="${id}">Reprogramar</button>
          <button class="btn btn-sec corr-rojo" type="button" data-cancel="${id}">Cancelar</button></div>`;
      });
      enlazar();
    };

    enlazar = () => {
      agenda.querySelectorAll("[data-cancel]").forEach((b) => (b.onclick = () => {
        const id = b.dataset.cancel;
        confirmar(b.closest("td"), `¿Cancelar la cita ${id}?`, async () => {
          try { const r = await enviar(`../api/panel/citas/${id}/cancelar`); aviso(cajaMsg, true, r.mensaje); }
          catch (e) { aviso(cajaMsg, false, e.message); }
          await recargar();
        });
      }));
      agenda.querySelectorAll("[data-repro]").forEach((b) => (b.onclick = () => {
        const id = b.dataset.repro, td = b.closest("td"), antes = td.innerHTML;
        const man = new Date(Date.now() + 86400000);
        const min = `${man.getFullYear()}-${String(man.getMonth() + 1).padStart(2, "0")}-${String(man.getDate()).padStart(2, "0")}`;
        td.innerHTML = `<div class="corr-caja">
          <input type="date" min="${min}" value="${min}" aria-label="Nueva fecha">
          <select aria-label="Nueva hora">${HORAS.map((h) => `<option>${h}</option>`).join("")}</select>
          <button class="btn btn-sec" type="button" data-ok>Guardar</button>
          <button class="btn btn-sec" type="button" data-no>No</button></div>`;
        td.querySelector("[data-no]").onclick = () => { td.innerHTML = antes; enlazar(); };
        td.querySelector("[data-ok]").onclick = async (e) => {
          e.target.disabled = true; e.target.textContent = "…";
          try {
            const r = await enviar(`../api/panel/citas/${id}/reprogramar`,
              { fecha: td.querySelector("input").value, hora: td.querySelector("select").value });
            aviso(cajaMsg, true, r.mensaje);
            await recargar();
          } catch (err) { aviso(cajaMsg, false, err.message); e.target.disabled = false; e.target.textContent = "Guardar"; }
        };
      }));
    };

    new MutationObserver(decorar).observe(agenda, { childList: true });
    decorar();
  }

  // ------------------------------------------------ Propuestas por responder
  const porResp = el("por-responder");
  if (porResp) {
    const cajaMsg = document.createElement("div");
    porResp.closest("div").before(cajaMsg);
    const recargar = () => (typeof cargarPorResponder === "function" ? cargarPorResponder() : Promise.resolve());

    const decorar = () => {
      porResp.querySelectorAll("[data-aceptar]").forEach((b) => {
        if (b.parentElement.querySelector("[data-rechazar]")) return;
        b.insertAdjacentHTML("afterend", ` <button class="btn btn-sec corr-rojo" type="button" data-rechazar="${b.dataset.aceptar}" style="padding:6px 10px">Rechazó ✗</button>`);
        const td = b.closest("td"); td.style.whiteSpace = "nowrap";
      });
      porResp.querySelectorAll("[data-rechazar]").forEach((b) => (b.onclick = () => {
        const id = b.dataset.rechazar;
        confirmar(b.closest("td"), `¿El cliente rechazó la propuesta ${id}?`, async () => {
          try { const r = await enviar(`../api/panel/t2/propuestas-por-responder/${id}/rechazar`); aviso(cajaMsg, true, r.mensaje); }
          catch (e) { aviso(cajaMsg, false, e.message); }
          await recargar();
        }, () => recargar());
      }));
    };
    new MutationObserver(decorar).observe(porResp, { childList: true });
    decorar();
  }
})();
