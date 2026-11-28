# Cambios respecto a jed2k original (`core/`, Apache-2.0)

Generado por `tools/recortar_core_jed2k.py` (recorte, ver `AUDITORIA.md`) y dos parches propios para reproducir mientras baja:

- `PiecePicker.setStartHint(int)` / `havePieceIndex(int)`: el selector de partes pedía siempre desde la primera; con la sugerencia sigue desde la parte indicada
  (y da la vuelta). Se usa tras un salto de posición del reproductor. Una sugerencia fuera de rango se ignora.
- `Transfer.setStartHint` y `TransferHandle.setStartHint(int)`: el acceso sincronizado con la sesión, igual que `pause()`/`resume()`.

Sin esos dos parches el comportamiento es el original. Probado en `tools/prueba_jed2k/Prueba.java`.
