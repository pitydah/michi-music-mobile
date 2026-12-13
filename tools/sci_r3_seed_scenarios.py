#!/usr/bin/env python3
"""Seed the canonical SCI-R3 adversarial matrix (120 scenarios).

Definitions are reconstructed from the documented SCI-R2/R3 risk families and
existing regression inventory because the original 85-row table is not present
in the repository.  Results are never invented: every row starts NOT_RUN.  The
matrix is written once; later execution updates it in place.
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "docs" / "development" / "super-cross-integration" / "SCI_R3_ADVERSARIAL_MATRIX.json"

FAMILIES: list[tuple[str, list[tuple[str, str, str]]]] = [
    ("UI9_INSTALL", [
        ("Cola no vacía; autoridad válida; índice 0.", "Submit con autoPlay y admisión Allowed.", "Cola exacta instalada, un solo Play, vector e índice exactos."),
        ("Cola de 3 pistas; índice 1.", "Submit con autoPlay y admisión Allowed.", "Instala índice 1 y emite exactamente un Play."),
        ("Cola de 3 pistas; índice final.", "Submit con autoPlay y admisión Allowed.", "Instala el último índice sin desbordar la cola."),
        ("Dos ocurrencias de la misma pista con entryId distinto.", "Reproducir la segunda ocurrencia.", "La ocurrencia activa es la solicitada, no firstOrNull."),
        ("Autoridad válida; autoPlay=false.", "Preparar cola para handoff.", "Cola preparada, cero Play, sin consumir consentimiento."),
        ("Admisión Rejected tras instalar.", "Submit con autoPlay.", "Installed=true, playDispatched=false, epoch reanudable, cero Play."),
        ("Admisión RecoveryPending(7).", "Submit con autoPlay.", "Installed=true, transactionId 7 conservado, cero Play."),
        ("Admisión PlaybackHandled.", "Submit con autoPlay.", "Installed=true, cero Play, sin confirmar la intención de otro dueño."),
        ("Proveedor pierde revalidación tras Pause.", "Submit.", "Ninguna mutación de items ni Play; retorno NotInstalled."),
        ("Autoridad revocada después de prepare.", "Submit con autoPlay.", "Cero Play y sin reportar instalación confirmada."),
    ]),
    ("AUTHORITY_LEASE", [
        ("Origen humano explícito y lease válido.", "Play local.", "Un Play autorizado."),
        ("Callback automático sin gesto humano.", "Resume automático sensible.", "Rechazado; no adquiere lease humano."),
        ("Recuperación sensible sin origen humano.", "Solicitar Play.", "Rejected, no Handled."),
        ("Lease humano ya consumido.", "Reintentar el mismo Play.", "Rechazado; lease de un solo uso."),
        ("Lease emitido para ocurrencia A.", "Aplicarlo a ocurrencia B.", "Rechazado por identidad de ocurrencia."),
        ("Lease activo.", "Reemplazar la cola.", "La lease anterior queda revocada."),
        ("Lease activo.", "Cambiar la ruta de salida.", "La lease anterior queda revocada."),
        ("Lease activo.", "Reconectar el controller.", "La lease anterior queda revocada."),
        ("Recuperación propia en curso.", "Repetir la solicitud idéntica.", "Misma transacción, sin segundo Play."),
        ("Recuperación de A en curso.", "Solicitar B.", "Rechazado; no se reporta Handled."),
    ]),
    ("USB_HOTPLUG", [
        ("Reproducción activa por DAC USB.", "Retirar el DAC.", "Pausa y latch de recuperación; sin Play posterior."),
        ("Cola preparada sin reproducir.", "Retirar el DAC.", "La cola no se vuelve audible."),
        ("DAC conectado; gesto humano disponible.", "Reanudar.", "Reinicio pausado autorizado, sin autoplay."),
        ("DAC conectado sin gesto.", "Intento automático.", "No reinicia."),
        ("Recuperación pendiente.", "Retirar el DAC.", "La recuperación termina fallida y se informa."),
        ("Cola instalada, Play aún no emitido.", "Hotplug.", "Cero Play."),
        ("Permiso USB concedido.", "Revocar permiso.", "Sesión cerrada y sin nuevos Play."),
        ("Descriptor USB presente.", "Desaparece durante el install.", "Fallo cerrado sin mutación parcial."),
        ("DAC A activo.", "Cambiar a DAC B.", "No hereda consentimiento de A."),
        ("Commit CUE en curso.", "Retirar el DAC.", "Fallo atómico; sin estado parcial."),
    ]),
    ("HAL_ROUTE", [
        ("Mezclador DEFAULT disponible.", "Adquirir lease y liberar.", "Lease propio liberado sin residuo."),
        ("Nueva generación AudioTrack.", "Leer HAL.", "Readback asociado a la generación correcta."),
        ("Route observer asíncrono.", "Callback tardío.", "No reautoriza un contexto revocado."),
        ("Transición exclusiva de laboratorio.", "Play sin recuperación adquirida.", "Rechazado, no Handled."),
        ("Transición exclusiva con recuperación propia.", "Play.", "RecoveryPending con transactionId."),
        ("Handoff preparado.", "Cambio de ruta.", "La preparación no se convierte en Play."),
        ("A2DP activo.", "Cambio de endpoint Bluetooth.", "Revalida autoridad antes de continuar."),
        ("API 36 multiruta.", "Ciclo de vida de eventos.", "Eventos correlacionados, sin duplicados."),
    ]),
    ("MANUAL_STALL", [
        ("Contexto de stall activo.", "Seek directo UI9.", "Invalida el contexto antes del dispatch."),
        ("Contexto de stall activo.", "Pause directo UI9.", "Invalida el contexto."),
        ("Contexto de stall activo.", "Reemplazo explícito.", "Invalida antes de resolver la nueva cola."),
        ("Stall activo en pista 0.", "Insertar pista inerte después.", "Conserva el contexto."),
        ("Stall activo en pista 1.", "Retirar pista anterior.", "Conserva la ocurrencia activa."),
        ("Stall activo en pista 1.", "Retirar la pista activa.", "Invalida el contexto."),
        ("Stall activo.", "Install externo MediaSession.", "Invalida mediante el callback del servicio."),
        ("Stall activo.", "Seek externo admitido.", "Invalida proporcionalmente."),
    ]),
    ("RECOVERY_PENDING_LIFECYCLE", [
        ("RecoveryPending(tx) emitido.", "Recuperación termina con éxito.", "Resultado terminal único; cero segundo Play."),
        ("RecoveryPending(tx) emitido.", "Recuperación falla.", "Fallo terminal informado; no se declara éxito."),
        ("RecoveryPending(tx) emitido.", "Recuperación cancelada.", "Cancelación terminal informada."),
        ("RecoveryPending(tx) emitido.", "Autorización revocada.", "Revocación terminal informada."),
        ("Resultado de tx antigua.", "Llega tras reemplazo de cola.", "Ignorado; no afecta la nueva cola."),
        ("Resultado de tx antigua.", "Llega tras cambio de ruta.", "Ignorado."),
        ("Dos esperas de la misma tx.", "Resolver.", "Idempotente; un solo consumidor notificado."),
        ("Recuperación en curso.", "Publicar resultado.", "Se publica exactamente una vez."),
        ("usbResumeInProgress activo.", "Éxito terminal.", "La bandera se limpia."),
        ("usbResumeInProgress activo.", "Fallo terminal.", "La bandera se limpia."),
        ("usbResumeInProgress activo.", "Cancelación.", "La bandera se limpia."),
        ("tx de cola A en curso.", "Reemplazar por cola B.", "tx no se filtra a B ni bloquea B."),
    ]),
    ("PLAYBACK_HANDLED", [
        ("Otro dueño legítimo posee el Play.", "Solicitud local.", "No duplica el Play."),
        ("No existe transacción propietaria.", "Solicitud local.", "Rechazada; no Handled."),
        ("Transición exclusiva sin tx adquirida.", "Solicitud local.", "Rechazada; no Handled."),
        ("Misma ocurrencia y ruta que la tx propietaria.", "Solicitud duplicada.", "Se correlaciona con la tx existente."),
        ("Solicitud de ocurrencia distinta.", "Solicitud duplicada.", "No se confirma el epoch ajeno."),
        ("Handoff en preparación.", "Play local concurrente.", "No se trata como gestionado sin dueño."),
        ("Handled informado.", "El dueño falla después.", "El llamador recibe fallo, no éxito."),
        ("Handled terminado.", "Nueva acción humana.", "Se permite una nueva transacción."),
    ]),
    ("REVOCATION_ABA", [
        ("Generación de cola A.", "Instalar B y volver a A.", "La generación ABA no revalida la intención vieja."),
        ("Generación obsoleta.", "Submit.", "Rechazado."),
        ("Recibo viejo.", "Provider recargado.", "El recibo viejo no autoriza commit."),
        ("Submit en curso.", "Reconectar controller.", "Fallo cerrado."),
        ("Submit en curso.", "Destruir servicio.", "Fallo cerrado sin Play."),
        ("Install en curso.", "Transferir autoridad.", "La transferencia no hereda instalación parcial."),
        ("Cliente receptor retirado.", "Remove tardío.", "Fenced; no afecta al cliente nuevo."),
        ("SSE reconnecting.", "Rotación de token.", "Reconexión con token vigente."),
        ("Endpoint remoto cambia de epoch.", "Comando en vuelo.", "Rechazado fuera de secuencia."),
        ("Confirmación remota duplicada.", "Repetir secuencia.", "Rechazada; no confirma estado falso."),
    ]),
    ("MEDIASESSION_LEGACY", [
        ("API 31; controller nulo.", "Media key Play.", "Se usa el gate legacy."),
        ("API 32; controller nulo.", "Media key Play.", "Se usa el gate legacy."),
        ("API 33.", "Media key Play.", "Delegado a MediaSession, no al gate legacy."),
        ("API 31; sin lease.", "Play sensible.", "Rechazado."),
        ("API 31; lease válido.", "Play sensible.", "Permitido una sola vez."),
        ("Sesión compuesta sin bindings.", "Play.", "Falla cerrado."),
        ("Player no relacionado.", "Play.", "No aceptado."),
        ("Sesión legacy.", "Remove/move.", "Cruza la invalidación proporcional."),
    ]),
    ("HANDOFF", [
        ("Cola local preparada.", "Prepare para handoff.", "No adquiere consentimiento de Play."),
        ("Mobile → Micro Server.", "Transferir cola pausada.", "Preparada, sin autoplay."),
        ("Micro Server → Mobile.", "Transferir cola pausada.", "Preparada, sin autoplay."),
        ("Handoff preparado.", "Resume sin consentimiento acústico.", "Rechazado."),
        ("Handoff preparado.", "Recuperación pendiente falla.", "Fallo informado."),
        ("Preparación en curso.", "Cambia la autoridad.", "Se cancela o falla cerrado."),
        ("Preparación completada.", "Endpoint tardío cambia.", "No se reproduce automáticamente."),
        ("Cola pausada.", "Completar transferencia.", "Nunca autoplay."),
        ("Consentimiento expirado.", "Resume de handoff.", "Rechazado."),
        ("Handoff falla.", "Continuar en local.", "La autoridad local se conserva."),
    ]),
    ("RECEIVER_CUE_SAF", [
        ("Reproducción activa.", "Remove remoto de la ocurrencia activa.", "Invalida la autoridad."),
        ("Reproducción activa.", "Remove remoto inerte.", "No invalida."),
        ("Reproducción activa.", "Move remoto de la ocurrencia activa.", "Conserva identidad exacta."),
        ("Reproducción activa.", "Move remoto inerte.", "No invalida."),
        ("Cola pausada con wasPlaying=true.", "setPlayWhenReady externo.", "Revalida autoridad antes de reanudar."),
        ("Dos ocurrencias de la misma pista.", "Import CUE.", "Cada ocurrencia conserva entryId."),
        ("CUE externo multiarchivo.", "Preview.", "Selección SAF y filas canónicas conectadas."),
        ("Grant SAF.", "Revocar antes de reimportar.", "Falla cerrado."),
        ("Presupuesto de grants.", "Añadir sin evicción.", "No se pierden permisos existentes."),
        ("Programa CUE externo en conflicto.", "Importar.", "La autoridad válida gana; sin duplicado."),
        ("Fallo a mitad de commit CUE.", "Reintentar.", "Estado atómico, sin cola parcial."),
        ("Restauración de cola.", "Índice desplazado.", "Restaura por ocurrencia, no por índice."),
    ]),
    ("DSP_TRUTH_PERSISTENCE_CONCURRENCY", [
        ("ReplayGain cuatro encodings.", "Reproducir.", "Ganancia y rampa por frame verificadas."),
        ("PEQ con 16 filtros.", "Editar banda final.", "Se edita la banda vigente, no copia obsoleta."),
        ("Perfil Crossfeed revisado.", "Cambiar intensidad.", "Recibo causal por revisión exacta."),
        ("Precision Sink.", "Cuantizar.", "Una sola cuantización, sin recuantización upstream."),
        ("Signal Truth.", "Comparar solicitado/observado.", "Etiquetas honestas; no se inventa medición."),
        ("Now Playing.", "Cambiar ocurrencia.", "Identidad de ocurrencia correcta."),
        ("Aero con reduced motion.", "Pausar lifecycle.", "Fase detenida sin cargas nuevas."),
        ("Proceso muerto.", "Restaurar cola SAF.", "Restauración pausada por identidad."),
        ("Audio focus perdido.", "Volver a ganar.", "No autoplay sin consentimiento."),
        ("Dos submits concurrentes.", "Resolver generaciones.", "La más reciente vence; la vieja no publica."),
        ("Biblioteca grande.", "Scroll.", "Sin escaneo extra ni recomposición patológica."),
        ("Renegociación de formato.", "Resume rechazado.", "Resultado de formato y transporte separados."),
        ("Handoff y recovery simultáneos.", "Resolver.", "Cero doble Play."),
        ("Comando MediaSession tardío.", "Llega tras transferencia.", "Rechazado por autoridad."),
    ]),
]


def main() -> int:
    if OUT.exists():
        print(f"refusing to overwrite {OUT}")
        return 2
    rows = []
    number = 0
    for family, entries in FAMILIES:
        for precondition, operation, expected in entries:
            number += 1
            rows.append({
                "id": f"SCN-{number:03d}",
                "family": family,
                "precondition": precondition,
                "operation": operation,
                "expected": expected,
                "test": None,
                "result": "NOT_RUN",
                "sha": None,
                "status": "PENDING",
                "limitation": "Definición reconstruida desde las familias de riesgo documentadas; "
                              "la tabla histórica fila a fila no está en el repositorio.",
            })
    if len(rows) != 120:
        raise SystemExit(f"expected 120 scenarios, generated {len(rows)}")
    payload = {
        "sprint": "SCI-R3",
        "minimum": 120,
        "historical_reference_minimum": 100,
        "provenance": "RECONSTRUCTED_FROM_DOCUMENTED_RISK_FAMILIES_AND_TEST_INVENTORY",
        "note": "No historical result is claimed. Rows become PASS only with an executed "
                "test/audit at an ancestor commit of HEAD.",
        "scenarios": rows,
    }
    OUT.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"wrote {len(rows)} scenarios to {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
