"""Modelo de la lógica de emisión a la tele (RetransmisionHls.parsear/inicio, Dlna.sondeo, CastGoogle.refrescar, PlaybackService.emitirA)."""

# ---------------------------------------------------------------- HLS: ¿por dónde empieza la retransmisión?
def parsear(txt):
    seq, fin, vod, evento, segs = 0, False, False, False, []
    for raw in txt.splitlines():
        t = raw.strip()
        if not t: continue
        if t.startswith("#EXT-X-MEDIA-SEQUENCE:"): seq = int(t.split(":")[1])
        elif t.startswith("#EXT-X-ENDLIST"): fin = True
        elif t.startswith("#EXT-X-PLAYLIST-TYPE:"):
            v = t.split(":")[1].strip().upper()
            if v == "VOD": vod = True
            elif v == "EVENT": evento = True
        elif t.startswith("#"): pass
        else: segs.append(t)
    return dict(seq=seq, segs=segs, fin=fin or vod, desde_inicio=fin or vod or evento)

def primer_segmento(l):
    return l["seq"] if l["desde_inicio"] else max(l["seq"], l["seq"] + len(l["segs"]) - 2)

def lista(cabecera, n, seq=100, fin=False):
    return "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:%d\n%s" % (seq, cabecera) + "".join("#EXTINF:6.0,\nseg%d.ts\n" % i for i in range(n)) + ("#EXT-X-ENDLIST\n" if fin else "")

casos = [
    ("directo (sin ENDLIST ni tipo)", lista("", 5), 103),                                   # los 2 últimos: 100+5-2
    ("VOD con ENDLIST (arreglo 0.10.3)", lista("", 500, fin=True), 100),
    ("PLAYLIST-TYPE:VOD sin ENDLIST (0.10.5)", lista("#EXT-X-PLAYLIST-TYPE:VOD\n", 500), 100),
    ("PLAYLIST-TYPE:EVENT (crece)", lista("#EXT-X-PLAYLIST-TYPE:EVENT\n", 30), 100),
]
for nombre, txt, esperado in casos:
    l = parsear(txt); p = primer_segmento(l)
    assert p == esperado, (nombre, p, esperado)
    print(f"  OK  HLS {nombre:42s} -> empieza en {p}  (fin de lista: {l['fin']})")
assert parsear(lista("#EXT-X-PLAYLIST-TYPE:VOD\n", 10))["fin"] and not parsear(lista("#EXT-X-PLAYLIST-TYPE:EVENT\n", 10))["fin"]
print("  OK  VOD sin ENDLIST se da por acabado tras enviar los segmentos; EVENT sigue esperando segmentos nuevos")

# ---------------------------------------------------------------- DLNA: ¿«terminó» o «paró nada más empezar»?
def clasifica(t_desde_sono_s, pos_s, dur_s, estado="STOPPED", ha_sonado=True):
    parado = estado in ("STOPPED", "NO_MEDIA_PRESENT")
    pronto = ha_sonado and parado and t_desde_sono_s < 25 and pos_s < 20 and (dur_s <= 0 or dur_s > 45)
    return ("fin" if ha_sonado and parado and not pronto else "error" if pronto else "-")

assert clasifica(3, 0, 7200) == "error"          # paró a los 3 s sin avanzar en un vídeo de 2 h -> NO es «terminó»
assert clasifica(3, 0, 0) == "error"             # sin duración conocida, igual
assert clasifica(7200, 7195, 7200) == "fin"      # terminó de verdad tras 2 h
assert clasifica(1800, 1790, 7200) == "fin"      # la tele paró a media película (no es un arranque fallido)
assert clasifica(8, 8, 30) == "fin"              # un clip corto de 30 s sí puede terminar enseguida
assert clasifica(5, 0, 7200, estado="PLAYING") == "-"
print("  OK  DLNA: parar a los pocos segundos sin avanzar -> error; terminar de verdad / clips cortos -> fin")

# ---------------------------------------------------------------- salto de reanudación (DLNA)
def salto(p_ms, dur_ms, espera_ms):
    if p_ms <= 5000: return "sin salto"
    if dur_ms > 0:
        return "salta" if p_ms < dur_ms - 20000 else "se omite (cae al final)"
    return "se omite (sin duración)" if espera_ms > 10000 else "espera"
assert salto(3_600_000, 7_200_000, 1000) == "salta"
assert salto(7_190_000, 7_200_000, 1000) == "se omite (cae al final)"
assert salto(36_000_000, 7_200_000, 1000) == "se omite (cae al final)"      # posición con desfase de PTS (10 h) -> antes terminaba al instante
assert salto(600_000, 0, 3000) == "espera" and salto(600_000, 0, 11000) == "se omite (sin duración)"
print("  OK  salto de reanudación: solo si la tele da una duración y el punto cae antes del final")

# ---------------------------------------------------------------- emitirA: posición de inicio y Chromecast
def pos_inicio(pos0, ln):
    return 0 if (pos0 < 0 or (ln > 0 and pos0 >= ln - 15000)) else pos0
assert pos_inicio(-1, 0) == 0 and pos_inicio(7_190_000, 7_200_000) == 0 and pos_inicio(600_000, 7_200_000) == 600_000 and pos_inicio(600_000, 0) == 600_000
def cast_current_time(directo, pos): return pos if (not directo and pos > 5000) else 0
assert cast_current_time(True, 600_000) == 0 and cast_current_time(False, 600_000) == 600_000 and cast_current_time(False, 3000) == 0
print("  OK  la posición nunca cae a <15 s del final y en un directo (LIVE) de Chromecast no se salta")
print("TODO OK")
