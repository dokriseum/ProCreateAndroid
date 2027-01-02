# 13 – Ausbau (M4): Anforderungen

Diese Spec beschreibt, was nach M3 dazukommt. Die Pakete stehen in `android/12_roadmap.md`, hier steht das Verhalten. Richtschnur bleibt die Bedienung aus `referenz/`, umgesetzt für Android: Stifte vieler Hersteller, Finger, Tastatur, sehr unterschiedliche GPUs und wenig Arbeitsspeicher.

- **Lücke:** Stand der Prüfung am 2026-12-23 gegen Specs und Quelltext, nicht auf einem Gerät.
- **Zahlen** sind Startwerte und dürfen nach Messung auf Geräten geändert werden.
- Alles, was nur die Anzeige ändert, lässt Export, Pipette, Vorschaubild und Zeitraffer unberührt.
- Jede Änderung am Dokument ist ein Rückgängig-Schritt. Neue Funktionen stehen anfangs auf „aus", wenn sie gewohntes Verhalten ändern.

## 1. Stabilität auf Android

### 1.1 GPU-Verlust und Speicherdruck (M4-RD-01)
**Lücke (vor diesem Paket):** Der Kern behandelte weder den Verlust des GPU-Geräts noch `onTrimMemory`. Ebenen lagen immer vollständig auf der GPU.

- Geht das GPU-Gerät verloren, legt die App es neu an und lädt den letzten gespeicherten Stand. Ein Banner sagt, was fehlt. Aus einem verlorenen Gerät wird nie gespeichert, sonst überschreibt ein leeres Bild den guten Stand.
- Ebenen, an denen gerade nicht gearbeitet wird, wandern bei Bedarf komprimiert in den Arbeitsspeicher und danach auf den Speicher des Geräts. Die aktive Ebene bleibt immer auf der GPU.
- Lehnt die GPU eine Textur ab, werden zuerst Ebenen ausgelagert und der Aufruf wiederholt. Erst danach kommt eine Meldung.
- Wurde die App im Vordergrund wegen Speichermangel beendet, startet sie mit kleinerem Budget. Nach mehreren sauberen Sitzungen steigt es wieder.
- Bei `onTrimMemory` gibt die App zuerst Vorschaubilder und Caches frei, dann ruhende Ebenen, zuletzt alte Undo-Tiles (auf den Gerätespeicher).
- **Abnahme:** Test mit erzwungenem Geräteverlust während Strich, Speichern und Export: der gespeicherte Stand bleibt lesbar. 40 Ebenen bei 4096 × 4096 lassen sich auf einem Gerät mit 4 GB RAM öffnen und bemalen.

> **Stand M4-RD-01:** Umgesetzt sind Auslagern (GPU → Arbeitsspeicher → Datei), Wiederöffnen nach einem Ausfall mit Banner, `onTrimMemory` und das lernende Budget (`MemoryBudget`: 12 % des Arbeitsspeichers für Ebenen auf der GPU, 6 % für komprimierte Kopien, jeweils in Grenzen; nach Speichermangel × 0,7, nach fünf sauberen Sitzungen wieder mehr). Fällt die Grafik binnen einer Minute erneut aus, geht es zur Galerie zurück. Geprüft mit nachgestelltem Ausfall und mit Bildvergleich zwischen unbegrenztem und winzigem Budget, auf Vulkan ohne Gerät. Rechnermessung mit dem Budget eines 4-GB-Geräts und Software-Vulkan: 40 voll belegte Ebenen bei 4096 × 4096 brauchen samt GPU-Speicher höchstens 1,57 GB (die Ebenen allein wären ohne Auslagern 2,5 GB); erstes Bild und Ebenenwechsel dauerten dabei je rund 15 s, weil alle Ebenen einmal durch den Atlas müssen. **Offen:** dieselbe Messung auf einem Gerät mit 4 GB samt Dauer des Ebenenwechsels, echter Treiber-Reset, GLES auf dem Gerät, Undo-Tiles auf dem Gerätespeicher, Freigabe der Komposit-Caches bei Speicherdruck. Auf Geräten ohne Reset-Meldung für GLES wird ein Ausfall erst beim Präsentieren bemerkt.

### 1.2 Datensicherheit (M4-IO-01)
**Lücke:** Es gibt nur den aktuellen Stand; volles Gerät wird nicht gesondert gemeldet.

- Je Leinwand bleibt ein früherer Stand: der beim Öffnen vorgefundene und der vor Zuschneiden, Skalieren oder Glätten. Der neuere ersetzt den älteren. In der Galerie unter „Früheren Stand wiederherstellen", und auch das Wiederherstellen lässt sich zurücknehmen.
- Unveränderte Tiles teilen sich beide Stände, damit der Platzbedarf klein bleibt.
- Ist das Gerät voll, bleibt die Leinwand offen, der letzte Stand ganz und der Zeitraffer pausiert. Die Meldung kommt einmal und erst wieder, wenn ein Speichern gelungen ist.
- „Galerie prüfen" in der Hilfe sucht Leinwände mit fehlendem oder unlesbarem Manifest und stellt her, was sich lesen lässt.
- Ein lokales Protokoll hält App-Version, Gerät, GPU, Leinwandgröße, Pinselname, langsame Bilder und die letzten Aktionen fest. Keine Bilder, keine Titel. Es verlässt das Gerät nur, wenn jemand es selbst teilt.
- **Abnahme:** Schreibtest mit absichtlich gefülltem Speicher an jeder Stelle des Speicherns; danach ist genau ein vollständiger Stand vorhanden.

> **Stand M4-IO-01:** Der frühere Stand ist ein zweites Manifest (`previous.json`, Aufbau in Spec 09 §1). Er entsteht mit der ersten Änderung am Bild nach dem Öffnen, bloßes Ansehen ersetzt nichts, ebenso wenig ein leerer Stand. Vor Zuschneiden, Skalieren und „Gruppe glätten" speichert die App erst und behält genau diesen Stand. Wiederherstellen: Kachel in der Galerie nach links wischen, Rückfrage mit Vorschau und Zeitpunkt. Bei vollem Gerät erscheint ein Banner; wer die Leinwand schließt, solange etwas ungespeichert ist, wird gefragt. Der Zeitraffer lässt immer 64 MB frei. „Galerie prüfen" steht in der Hilfe und zusätzlich im Sortieren-Menü der Galerie, weil man ohne lesbare Leinwand nicht in die Hilfe kommt. Es nimmt den früheren Stand, sonst baut es die Leinwand aus den Tiles neu (Namen, Füllmethoden und Gruppen sind dann weg, die Größe reicht bis zum äußersten Tile). Das Protokoll (`ActivityLog`, höchstens 400 Zeilen) zeigt die Hilfe erst an, dann lässt es sich teilen oder löschen. Langsam heißt: über 50 ms auf dem Render-Thread. Abstürze stehen ohne Meldungstext darin, weil der Dateinamen enthalten kann.
> Geprüft mit Schreibfehler und mit Abbruch an jedem einzelnen Schritt von Speichern und Wiederherstellen. **Offen:** volles Gerät und Oberfläche auf einem echten Gerät; Abstürze im Native-Kern landen nicht im Protokoll.

### 1.3 Flüssiges Malen auf schwacher Hardware (M4-RD-02)
**Lücke:** Kein Takt nach dem Bildwechsel des Systems, kein Arbeitslimit für schwere Pinsel.

- Ab Android 13 richtet sich der Zeichenstart nach der Frame-Timeline des Systems, damit sich keine Bilder stauen. Ältere Versionen behalten den heutigen Weg.
- Große oder nasse Pinsel dürfen je Bild nur so viel Arbeit auslösen, wie die GPU zuletzt geschafft hat. Der Rest folgt in den nächsten Bildern; das fertige Ergebnis ist dasselbe.
- Beim Absetzen friert nichts ein: der Reststrich wird weiter aufgetragen, der nächste Strich darf schon beginnen.
- Kompilierte Pipelines bleiben zwischen Starts erhalten (Vulkan). Stürzt der Treiber daran ab, wird die Datei beim nächsten Start verworfen.
- Bei hoher Gerätetemperatur oder im Energiesparmodus sinkt die Bildrate der Vorschau, nicht die Zahl der Eingabepunkte.
- **Abnahme:** Messung je Startpinsel bei 100, 500 und 1000 px; langsamstes Bild und Zeit nach dem Absetzen stehen im Bericht des Performance-Gates.

> **Stand M4-RD-02:** Der Takt kommt ab Android 13 von `AChoreographer_postVsyncCallback` auf einem eigenen Thread; höchstens zwei Bilder liegen gleichzeitig bei der GPU. Im Front-Buffer-Betrieb und auf älteren Versionen bleibt es beim bisherigen Weg. Kommt 100 ms kein Tick, zeichnet der Kern trotzdem.
> **Arbeitslimit:** `FrameBudget` schätzt aus den gemessenen GPU-Zeiten (Vulkan-Zeitstempel, GLES mit `GL_EXT_disjoint_timer_query`, sonst Dauer auf dem Render-Thread) Grundlast und Kosten je Arbeitseinheit. Aufgeteilt wird erst, wenn ein Bild über 33 ms kostet; mindestens ein Dab kommt immer dran. Kürzere Ziele machten es in der Messung schlechter, weil jede Portion das Zusammensetzen noch einmal kostet.
> **Ergebnis:** pixelgleich mit dem Zeichnen in einem Zug für alle Glaze-Modi, Dual Brush, Nassmischung, Wischen und Radieren; in den beiden Mischungs-Modi weicht der Software-Renderer an einzelnen Pixeln um eine von 255 Stufen ab, auch ohne Aufteilung über Bilder. Mit Alpha-Sperre oder weicher Auswahl hängt direktes Malen wie bisher davon ab, welche Dabs in dasselbe Bild fallen.
> **Rückgängig und andere Schritte** zeichnen einen offenen Strich erst fertig (höchstens 3 s) und warten so lange; Weitermalen wartet nicht.
> **Pipelines:** `pipelines.bin` im Code-Cache der App, gültig für genau eine GPU, einen Treiberstand und unsere Shader. Die Merkdatei `pipelines.inuse` liegt daneben, bis das erste Bild übergeben ist; findet der nächste Start sie vor, wird die Ablage gelöscht.
> **Bildrate der Vorschau:** 60 bei mäßiger, 30 bei starker Erwärmung oder im Energiesparmodus.
> **Rechnermessung** mit Software-Vulkan (alles auf der CPU, Leinwand 2048², Strich 0,4 s, Median aus drei Läufen; langsamstes Bild / fertig nach dem Absetzen, vorher → jetzt): Wischen 500 px 119 / 70 → 37 / 239 ms, Wischen 1000 px 282 / 163 → 44 / 1254 ms, nass 1000 px 110 / 256 → 112 / 1247 ms, nass 500 px 41 / 56 → 86 / 86 ms, normal 1000 px 55 / 73 → 95 / 111 ms, bis 100 px kaum ein Unterschied. Beim Wischen ruckelt also nichts mehr, dafür läuft der Rest länger nach; bei nassen und sehr großen normalen Pinseln ist auf der CPU kein Gewinn zu sehen.
> **Offen:** Der Bericht je Startpinsel (`./gradlew :benchmark:perfGate`, Tabelle in `benchmark/build/reports/perf/startpinsel.md`) ist gebaut, aber noch auf keinem Gerät gelaufen; die Grenzen in `budgets.json` sind bis dahin Annahmen. Ebenso ungeprüft auf Geräten: Takt, GLES-Zeitmessung, Verhalten bei Wärme.

### 1.4 Rückgängig über Sitzungen hinweg (M4-IO-04)
**Lücke:** Spec 09 speichert den Verlauf in Version 1 nicht.

- Nach dem erneuten Öffnen sind die letzten Schritte weiter rückgängig zu machen, begrenzt auf 50 Schritte oder 200 MB je Leinwand.
- Der Verlauf bleibt auf dem Gerät und fehlt in geteilten Dateien. Passt er nicht zum gespeicherten Bild, wird er verworfen.
- **Abnahme:** Prozess beenden, öffnen, zehn Schritte zurück und vor: pixelgleich.

### 1.5 Import und Export ohne Sackgasse (M4-IO-03)
**Lücke:** Exporte lassen sich nicht abbrechen; „In Galerie sichern" gibt es nicht als eigene Aktion.

- Alles über 0,5 s zeigt eine Karte mit Fortschritt und „Abbrechen". Abbrechen wirkt spätestens beim nächsten Bild oder der nächsten Ebene, halbfertige Dateien verschwinden.
- „In Galerie sichern" legt PNG, JPEG, GIF und MP4 über MediaStore ab, ohne Speicherberechtigung.
- Bilder, Pinsel und Paletten lassen sich in einem Zug mehrfach auswählen. Eine kaputte Datei hält die übrigen nicht auf; am Ende steht, welche fehlt und warum.
- Abgeschnittene oder veränderte Dateien führen in keinem Leser zum Absturz (Fuzz-Test je Format). Größen werden vor dem Reservieren von Speicher geprüft.
- PSD: CMYK-Dateien lesen und Textebenen als Text übernehmen, soweit die Schrift da ist, sonst als Raster mit Hinweis.
- Pinselbibliotheken mit 3000 Pinseln öffnen in unter 1 s; Vorschauen entstehen erst beim Scrollen.

> **Stand M4-IO-03:** Lange Aufträge laufen in Galerie und Leinwand über `BackgroundWork`: immer nur einer, Karte mit Fortschritt und „Abbrechen" nach 0,5 s. Jeder Lese- und Schreibschritt (Bild, Ebene, Seite, Dateistück) fragt nach, ob abgebrochen wurde. Beim Abbruch verschwinden angefangene Dateien, auch das Ziel von „Speichern unter", Einträge der Gerätegalerie, eigene Pinselbilder und beim Import in die Galerie die schon angelegten Leinwände. Das Lesen eines einzelnen Bilds durch den System-Decoder und das Kodieren eines einzelnen großen Bilds lassen sich nicht mittendrin anhalten.
> **In Galerie sichern:** Bilder nach `Pictures/Atelier`, Videos nach `Movies/Atelier`; aus Teilen, 3D, Animation, Zeitraffer und Galerie. Bis alles geschrieben ist, bleiben die Einträge unsichtbar.
> **Mehrfachimport:** Eine Liste am Ende nennt je fehlender Datei den Grund (nicht lesbar, zu groß, beschädigt, kein Speicherplatz, zu viele Ebenen).
> **Beschädigte Dateien:** Fuzz-Tests mit festem Startwert für PSD, TIFF, `.procreate`, Property-Listen, LZO, LZ4, OBJ, MTL, glTF, GLB, alle Palettenformate, PNG der Pinsel, `.abr`, `.brush`, `.brushset` und das eigene Pinselformat. PDF und Fotos liest das System, sie sind nicht dabei. Eine Datei darf höchstens 90 % des Speichers belegen, den Android der App gibt.
> **PSD:** CMYK mit 8 und 16 Bit über das Druckmodell aus Spec 05 §4, ohne eingebettetes Profil. Textebenen werden Text bei einem einzigen Stil und ohne Drehung oder Verzerrung, wenn die Schrift eingebaut oder importiert ist (Vergleich über den PostScript-Namen); sonst bleibt das Bild, und ein Hinweis nennt fehlende Schriften. Nur an selbst gebauten Dateien geprüft.
> **Pinsel:** 3000 Pinsel laden und zeigen auf dem Emulator in 631 ms (Grenze im Gerätetest: 1 s). Zeilen, Vorschauen und eigene Bilder entstehen erst, wenn sie sichtbar sind oder der Pinsel benutzt wird. Alle Bilder einer Pinseldatei liegen beim Import zusammen im Speicher; sehr große Sets werden deshalb mit „Zu groß" abgelehnt.

## 2. Eingabe und Gesten

### 2.1 Stifte und Finger (M4-IN-01)
**Lücke:** Start ohne Druck, simulierter Druck und Schutz vor dem Screenshot-Griff fehlen.

- Manche Stifte melden die Berührung schon knapp über dem Glas mit Druck 0. Hat ein Stift einmal Druck gemeldet, beginnt der Strich erst, wenn Druck da ist. Stifte ganz ohne Drucksensor malen mit vollem Druck.
- Fehlt das Abheben oder bricht das System die Berührung ab, endet der Strich sauber und das Protokoll vermerkt es.
- **Druck für Finger** (Option): langsam = kräftig, schnell = leicht, Einfluss einstellbar, mit Ein- und Auslauf. Danach gelten die Druckeinstellungen des Pinsels.
- **Versatz** zwischen Spitze und Strich in X und Y, je Stift gespeichert.
- Fängt das System Drei-Finger-Gesten für Bildschirmfotos ab, erklärt ein Hinweis, wo man das abschaltet, und öffnet auf Wunsch die Systemeinstellung.
- Stift und Finger wirken gleichzeitig: □ halten und malen, während des Strichs mit einem Finger die Form perfekt machen, beim Schweben mit der anderen Hand Größe (Spreizen) und Deckkraft (Ziehen) ändern.
- Seitentasten: beide Tasten frei belegbar, auch mit Rückgängig, vorherigem Pinsel und Radieren, solange gedrückt.
- **Abnahme:** Aufgezeichnete Eingaben von mindestens vier Herstellern laufen als Test mit.

> **Stand M4-IN-01:** Umgesetzt, die Abnahme ist offen: Aufnahmen echter Stifte fehlen. Die Tests laufen mit vier nachgestellten Profilen (Druck sofort, Druck 0 über dem Glas, ohne Druckachse, Druckachse ohne Werte) und eingespeisten Events auf dem Emulator. Verhalten in Spec 02 §3.2. Größe und Deckkraft beim Schweben gehen nur, wenn das Gerät Finger neben dem schwebenden Stift überhaupt meldet; das und □ halten beim Malen mit dem Stift sind an echter Hardware zu prüfen. Eine Seitentaste, die erst während des Strichs gedrückt wird, ändert den laufenden Strich nicht.

### 2.2 Ansicht (M4-UI-01)
- **Werteansicht:** Leinwand in Helligkeitsstufen nach Leuchtdichte, Kontrast einstellbar.
- **Durchpausen:** alle Ebenen außer der aktiven treten zurück (Regler, Start 70 %). Bei aktiver Animation ist es aus, dort übernimmt die Zwiebelhaut.
- **Drehung:** „Aufrecht" dreht um die Bildschirmmitte zurück. Schalter: Zwei-Finger-Geste dreht nicht mit, schnelles Zusammenziehen passt nicht ein.
- **Glättung** auch über 400 % als Schalter. **Ansicht spiegeln** über Tastenkürzel, ohne die Leinwand zu ändern.
- Erreichbar über Aktionen › Leinwand, QuickMenu und Kürzel.

> **Stand M4-UI-01:** Aktionen › Leinwand › „Ansicht…" öffnet das Panel mit allen Schaltern. Im QuickMenu (Gruppe Ansicht) gibt es Werteansicht, Durchpausen, Ansicht spiegeln, Aufrecht und Drehung sperren; Kürzel: G Werteansicht, T Durchpausen, F Ansicht spiegeln, R Aufrecht. Werteansicht, Durchpausen und Spiegeln gelten, bis die Leinwand geschlossen wird; Kontrast (50–200 %), Abdunkeln (10–100 %), Glättung, Drehsperre und Einpassen merkt sich die App.
> **Nur Anzeige:** Werteansicht und Glättung rechnet erst der letzte Schritt auf den Bildschirm. Durchpausen schwächt Ebenen nur im angezeigten Bild ab; Pipette, Export, Vorschaubild, Zeitraffer und Zusammenführen nehmen die Deckkraft laut Dokument. Damit backt Zusammenführen auch die Zwiebelhaut nicht mehr ein. Gruppen treten als Ganzes zurück, außer die aktive Ebene liegt darin oder sie reichen durch. Über 400 % mit Glättung wird der sichtbare Ausschnitt erst zusammengesetzt und dann vergrößert, damit an Tile-Grenzen keine Naht entsteht.
> **Gespiegelt** arbeiten Malen, Gesten, Transformieren und Pfeiltasten in Bildschirmrichtung; die Zoomanzeige nennt „gespiegelt". Die Richtung der Bewegungsunschärfe folgt jetzt auch der gedrehten Ansicht. Pfeiltasten verschieben beim Transformieren jetzt wirklich; vorher nahm die Oberfläche sie für den Fokus. Die 3D-Ansicht zeigt keine der Hilfen, das Panel sagt es und sperrt die Schalter.
> Geprüft mit Bildvergleich auf GLES und Vulkan und auf dem Emulator (Vulkan). **Offen:** Bildrate auf echten Geräten.

### 2.3 Tastatur und Schnellring (M4-UI-02)
- Jede Aktion der Kürzelliste neu belegbar; doppelte Belegung wird sofort gezeigt und lässt sich tauschen. Einzeln und insgesamt zurücksetzen. Systemkürzel sind gesperrt.
- Zusätzlich belegbar: Zoom, Drehen in Schritten, Verschieben. Taste halten und mit dem Stift ziehen verschiebt, dreht oder zoomt.
- **Schnellring:** öffnet an der Stiftspitze, innen die letzten Farben, außen die letzten Pinsel. Tippen übernimmt und schließt, daneben tippen schließt nur.

## 3. Pinsel

### 3.1 Lasso-Füllung (M4-BR-01)
- Der Weg des Strichs wird geglättet wie beim Pinsel und mit einer Geraden geschlossen. Innenflächen zählen nach der Umlaufregel „ungleich null", also füllt auch eine Acht beide Hälften. Mehrfaches Umfahren wird nicht dunkler.
- Es gelten Farbe, Deckkraft, Füllmethode, Auswahl, Alpha-Sperre und Papier. Mit dem Radierer verschwindet die umfahrene Fläche. Symmetrie füllt jede Kopie.
- Anzeige wahlweise als wachsende Fläche oder als Linie, die beim Absetzen gefüllt wird.
- Kein QuickShape währenddessen, nicht auf 3D-Modellen, nicht beim Wischen.
- **Abnahme:** Kosten je Bild hängen vom Zuwachs ab, nicht von der ganzen Fläche; schrittweise und in einem Zug gefüllt ergibt dasselbe Bild.

> **Stand M4-BR-01:** Umgesetzt; das Papier kam mit M4-BR-02 dazu (die Linie „bis zum Absetzen" bleibt ohne). Schalter für alle Pinsel: QuickMenu-Aktion „Lasso-Füllung an/aus" (Gruppe Pinsel und Farbe) oder Aktionen › Einstellungen; dort auch „bis zum Absetzen nur eine Linie zeigen". Je Pinsel: Pinselstudio › Eigenschaften › Lasso-Füllung. Beide Schalter der App bleiben gespeichert.
>
> - **Rechenweg (`LassoFill`):** Jeder neue Punkt ändert die Fläche um das Dreieck Anfang – voriger Punkt – neuer Punkt. Je Pixel steht die Umlaufzahl mal Deckung in 1/128, in ganzen Zahlen; gemeinsame Kanten heben sich exakt auf. Nur berührte Zellen von 64 × 64 Pixeln belegen Speicher, gehen an die GPU und lassen ihre Tiles neu zusammensetzen. Jede Symmetrie-Kopie zählt für sich, gezeigt wird die Vereinigung.
> - Größe, Form, Körnung, Rendering-Modus, Nassmischung und Dual Brush haben keine Wirkung; Stabilisierung schon. Die Fläche hängt dem Stift um das noch offene Kurvenstück nach, eine dünne Linie zeigt es.
> - Raster, Isometrie und Perspektive zwingen den Strich auf eine Gerade und gelten hier deshalb nicht. Ein Tipp oder eine Gerade füllt nichts und ergibt keinen Rückgängig-Schritt.
> - Offen: Messung auf echten Geräten.

### 3.2 Papier (M4-BR-02)
- Je Leinwand wählbar: Textur aus der Bibliothek oder eigenes Foto, Größe, Stärke (wie viel Farbe die Vertiefungen abweisen), Zahnung (wie hart der Übergang ist), Farbe und Sichtbarkeit unter dem Bild.
- Wirkt zusätzlich zur Körnung des Pinsels und liegt fest auf der Leinwand. Wischen nimmt kein Papier an.
- Was gemalt ist, bleibt, auch wenn das Papier später wechselt. Bei ausgeblendetem Hintergrund ist kein Papier zu sehen.
- Ein eigenes Foto wird zu einer nahtlosen Kachel in Graustufen, Tonwerte gespreizt.

> **Stand M4-BR-02:** Umgesetzt. Aktionen › Leinwand › Papier öffnet das Panel: Textur (eingebaute und eigene Körnungen), eigenes Foto, Größe 25–400 %, Stärke, Zahnung, Sichtbarkeit und Farbe. Die Farbe ist die Hintergrundfarbe der Leinwand. Jede Änderung lässt sich rückgängig machen, ein Reglerzug ist ein Schritt.
>
> - **Wer es annimmt:** Malen mit jedem Pinsel und die Lasso-Füllung, auch auf Masken. Ausnehmen im Pinselstudio › Eigenschaften › „Papier der Leinwand annehmen". Wischen, Radieren, ColorDrop und Ebenenfüllung nehmen keins an; der Radierer soll alles wegnehmen können.
> - **Rechenweg:** Die Kachel wird einmal in Leinwandauflösung gerechnet (höchstens 2048 Pixel), mit Stärke und Zahnung schon darin. Gesammelte Striche begrenzt sie als Ganzes, zusammen mit der Auswahl. „Gleichmäßig mischen" und „Intensiv mischen" malen direkt auf die Ebene, dort wirkt sie je Dab: mehrfaches Übermalen füllt bei Stärke unter 100 % die Vertiefungen nach und nach.
> - **Anzeige:** heller Grund bekommt Schatten in den Vertiefungen, dunkler Licht auf den Erhebungen. Sichtbarkeit 0 lässt nur die Wirkung auf die Pinsel.
> - **Foto:** mittleres Quadrat, Kachel bis 512 Pixel, ungleichmäßige Beleuchtung wird herausgerechnet, Ränder überblendet. Es liegt bei den eigenen Pinselbildern der App, die Leinwand speichert nur den Namen. Fehlt das Bild, malt die Leinwand ohne Papier.
> - **Export:** Schalter „Mit Papier" bei Bild und PDF, auch wenn das Papier nur dort weg soll; PSD immer ohne. Teilen aus der Galerie, Animation und Seiten zeigen es wie auf der Leinwand. Was das Papier an Farbe abgewiesen hat, fehlt in jedem Export.
> - Auf 3D-Leinwänden gibt es kein Papier.
> - Offen: Messung auf echten Geräten.

### 3.3 Studio und Bibliothek (M4-BR-04, M4-BR-05)
- **Zufall:** ein Tipp würfelt die Einstellungen in Grenzen, in denen der Pinsel noch sichtbar malt. Abbrechen stellt alles wieder her.
- **Vorschau** der Bibliothek wahlweise in der aktuellen Farbe, ohne die Striche neu zu rechnen.
- **Form- und Körnungseditor:** drehen, spiegeln, umkehren, nahtlos kacheln, Bild aus dem Studio exportieren.
- **Texturen in voller Auflösung:** Stempel über 512 px greifen auf große Bilder zurück, damit nichts pixelig wird.
- **Cursor** zeigt wahlweise den Umriss der echten Pinselform samt Drehung statt eines Kreises.

### 3.4 Import (M4-BR-03)
- GIMP und Krita: Spitze (auch mehrere Bilder je Pinsel), Abstand, Druck, Drehung, Streuung und Textur. Clip Studio Paint erst nach juristischer Prüfung.
- Nach dem Import zeigt eine Liste je Pinsel, was übernommen, angenähert oder weggelassen ist.

## 4. Farbe und Füllen

### 4.1 ColorDrop (M4-CL-01)
- Grenze wählbar: aktive Ebene, Referenz-Ebene oder alles Sichtbare. Gefüllt wird immer die aktive Ebene.
- **Lückenschluss** 0–32 px: die Füllung breitet sich nur dort aus, wo der Abstand zur nächsten Linie größer als die halbe Lücke ist, und wächst danach bis an die Linien heran. Ein Pixel unter der Linienkante wird mitgefüllt, damit kein heller Saum bleibt.
- Mit Symmetrie füllt ein Tropfen auch die gespiegelten Stellen (Option).
- Große Flächen rechnen im Hintergrund mit Abbrechen; die Füllung breitet sich sichtbar vom Tropfen her aus.

> **Stand M4-CL-01:** Umgesetzt. Panel „Füllen" unter Aktionen › Einstellungen › Füllen oder über „Optionen" neben „Füllung fortsetzen": Grenze (Standard: Referenz-Ebene, ohne eine die aktive Ebene), Lücken schließen (Standard aus) und „Auch gespiegelte Stellen füllen". Gilt app-weit für ColorDrop, SwatchDrop und „Füllung fortsetzen"; Umfärben und die automatische Auswahl nutzen es nicht.
> - **Alles Sichtbare:** das Bild wie angezeigt samt Hintergrund, auch mit Solo, aber ohne Papier und Zwiebelhaut.
> - **Lückenschluss:** Die Gebiete jenseits der Lücken wachsen gleich schnell zurück, deshalb endet die Füllung mitten in der Lücke und reicht trotzdem bis in die Ecken. Der Bildrand zählt als Linie. Ist die getroffene Stelle selbst enger als die Lücke, gilt dort eine kleinere.
> - **Symmetrie:** braucht eine Symmetrie-Hilfe und Assistiertes Zeichnen auf der Ebene; jede Stelle sucht mit ihrer eigenen Farbe.
> - **Hintergrund:** Die Fläche rechnet in einem eigenen Thread, das Zeichnen läuft weiter. Beim Ziehen des Schwellwerts zählt die jüngste Stellung. Die Ausbreitung dauert 80–320 ms. Rechnet eine übernommene Füllung länger als 0,4 s, erscheint „Abbrechen"; sie verschwindet dann auch aus dem Verlauf. Ein neuer Strich und Rückgängig warten auf ihr Ende.
> - **Rechenzeit** der Flächensuche (Release, Emulator mit 4 Kernen) bei 4096 × 4096: 28 ms ohne, 78 ms mit 8 px und 138 ms mit 32 px Lückenschluss. So oft kommt bei dieser Größe eine neue Vorschau; die Messung auf echten Geräten steht aus.

### 4.2 Farbpanel (M4-CL-02)
- Modelle HSB, HSL und OKLCh für Scheibe, Klassisch und Werte. Umschalten ändert die Farbe nicht.
- Klassisch wahlweise als Dreieck, auf Wunsch mit Farbton als Ring.
- Tipp auf ein Reglerende ändert um eine Einheit. Neben der aktuellen Farbe steht die Farbe vom Öffnen des Panels, antippen holt sie zurück.

## 5. Ebenen

### 5.1 Komfort (M4-LY-01)
- Farbmarkierung als Punkt neben dem Namen, acht Farben, auch für Gruppen. Der Farbname steht für TalkBack bereit.
- Deckkraft bei Mehrfachauswahl gilt für alle ausgewählten Ebenen als ein Schritt.
- Ist eine Maske aktiv, landet Eingefügtes als Helligkeit in der Maske. Ziel und Ergebnis nennt ein Banner.
- Pipette wahlweise nur aus der aktiven Ebene. Eine geschlossene Gruppe zeigt ein Bild ihres Inhalts.
- Beim Ziehen zeigt eine Lücke das Ziel, die Liste scrollt am Rand mit.

> **Stand M4-LY-01:** Umgesetzt.
> - **Farbmarkierung:** Ebenenoption und Sammelmenü „Farbmarkierung…", im Manifest als `tag`. Kopien, geglättete Gruppen und beim Zusammenführen die untere Ebene behalten sie; eine unbekannte Farbe aus einer neueren Version wird ignoriert.
> - **Deckkraft:** Der Regler am Füllmethoden-Kürzel gilt für alle ausgewählten Ebenen, wenn die angetippte dazugehört, ebenso der Regler im Sammelmenü. Alle bekommen denselben Wert. Die Füllmethode bleibt Sache der einzelnen Ebene.
> - **Maske:** gilt für „Einfügen" aus der Zwischenablage (Menü, QuickMenu, Strg + V), auch für Bilder aus anderen Apps. Das Bild liegt nach seiner Deckung über dem Maskeninhalt, wo es durchsichtig ist, bleibt die Maske. „Datei einfügen" und Fotos legen weiter eine Ebene an.
> - **Pipette:** Gestensteuerung › Pipette › „Nur aus der aktiven Ebene" bestimmt, womit jede Leinwand beginnt; der zweite Finger wechselt weiter für die geöffnete Leinwand. Ist eine Gruppe aktiv, gilt das fertige Bild.
> - **Bild der Gruppe:** nur eingeklappt, zusammengesetzt aus den Vorschaubildern der Ebenen mit Sichtbarkeit, Deckkraft, Masken und Clipping. Füllmethoden ohne Entsprechung im System nimmt es durch die nächstverwandte.
> - **Ziehen:** Die Lücke ist so eingerückt, wie die Ebene dort stünde. Masken und der Inhalt aufgeklappter Gruppen ziehen sichtbar mit.

### 5.2 Filterebenen (M4-LY-02)
- Eine Filterebene hat Werte statt Pixel und wirkt auf alles darunter, in einer Gruppe nur auf deren Inhalt, als Clipping-Ebene nur auf die Basis.
- Werte stehen im Manifest. Antippen öffnet dasselbe Panel wie die Anpassung, Abbrechen stellt die alten Werte her.
- Kennt eine ältere App-Version den Filter nicht, bleibt die Ebene samt Werten erhalten und wirkungslos.
- „Rasterisieren" legt eine Ebene mit dem sichtbaren Ergebnis an.

> **Stand M4-LY-02:** Umgesetzt mit Farbton/Sättigung/Helligkeit, Kurven, Farbbalance und Verlaufsumsetzung.
> - **Anlegen und ändern:** „+ Filter" im Ebenen-Panel, das Bedienfeld der Anpassung öffnet sich gleich (ohne Ebene/Stift). Anlegen und Einstellen sind ein Schritt, Abbrechen entfernt die neue Ebene wieder. Später öffnet ein Tippen auf das Zeichen der Ebene (statt einer Miniatur) oder „Filter bearbeiten" im Menü die Werte; Halten von „Vorschau" zeigt das Bild ohne den Filter.
> - **Rechnung:** im Shader je Pixel auf dem zusammengesetzten Bild, samt Hintergrundfarbe; die Deckung bleibt. Maske, Deckkraft und Füllmethode mischen das Ergebnis mit dem Bild darunter. Gegen die feste Anpassung geprüft für 8 und 16 Bit, GLES und Vulkan (±1/255).
> - **Gruppe:** Mit einem wirksamen Filter darin wird eine Gruppe als Ganzes zusammengesetzt, auch bei „Durchreichen". Füllmethoden ihrer Ebenen sehen dann das Bild unter der Gruppe nicht mehr.
> - **Clipping:** auf eine Ebene beschnitten, verändert der Filter nur deren Pixel, bevor ihre Maske, Deckkraft und Füllmethode gelten. Eine Filterebene ist selbst keine Clipping-Basis.
> - **Keine Pixel:** Malen, Füllen, Leeren, Umkehren, Transformieren und Kopieren gibt es nur für ihre Maske. Nach unten zusammenführen rechnet den Filter in die Ebene darunter ein, auf einen Filter selbst lässt sich nichts zusammenführen. Ausgeblendete Filter wirken beim Zusammenführen nicht.
> - **Speichern:** im Manifest als `filter` mit Art und Werten. Einen unbekannten Filter behält die Ebene unverändert, das Panel weist darauf hin.
> - **Rasterisieren:** Die Filterebene selbst wird zur Ebene mit dem Bild bis einschließlich ihr (bei sichtbarem Hintergrund also deckend), Maske, Deckkraft und Füllmethode sind eingerechnet.
> - **PSD:** Der oberste wirksame Filter einer Gruppe bzw. der obersten Ebene wird zur Bildebene mit dem Ergebnis, die Ebenen darunter bleiben ausgeblendet erhalten. Beschnittene Filter stecken in den Pixeln ihrer Basis.
> - **Malen darunter:** Es werden genauso viele Kacheln neu gerechnet wie ohne Filter. Die Messung der Latenz auf echten Geräten steht aus.
> - **Grenzen:** Das Bild einer eingeklappten Gruppe im Panel zeigt den Inhalt ohne Filter. Ein Strich auf eine Filterebene bewirkt nichts und wird wie bei Gruppen nicht gemeldet. Weitere Anpassungen als Filterebene folgen bei Bedarf.

### 5.3 Vektorebenen (M4-LY-03, Entwurf)
- Gemalt wird mit jedem Pinsel. Gespeichert werden Eingabepunkte, Pinselstand, Farbe, Größe und Seed; das Bild entsteht daraus neu und bleibt beim Vergrößern scharf.
- Radierer wählbar: Bereich verdecken, Strich teilen, ganzen Strich löschen.
- Auswahl nimmt Striche ganz oder schon bei Berührung. Verschieben, umfärben, Pinsel tauschen, Dicke ändern, Reihenfolge ändern.
- ColorDrop legt eine Fläche hinter die Striche oder färbt den getroffenen Strich um. SVG-Export mit Umrissen und Flächen.
- Vor dem Bau messen: Neuzeichnen bei 2000 Strichen und Dateigröße.

## 6. Auswahl, Transformieren, Anpassen

### 6.1 Auswahl und Transformieren (M4-SEL-01)
**Lücke:** Zahleneingabe und erweitertes Netz sind in Spec 06 offen; Inhalt außerhalb der Leinwand geht verloren.

- Breite, Höhe, Winkel und Position als Zahl, Seitenverhältnis sperrbar.
- Was beim Verschieben über den Rand gerät, bleibt mit der Ebene erhalten und lässt sich zurückholen (Schalter in den Einstellungen). Zuschneiden der Leinwand entfernt es.
- Freihand schließt sich beim Absetzen nahe am Start von selbst; der Schließpunkt bleibt für Polygonzüge.
- Netz mit frei wählbarer Teilung, Hilfslinien an anderem Inhalt.

### 6.2 Anpassungen (M4-FX-01, M4-FX-02)
- Neue Filter nach Nutzen: Tontrennung, Schwarz-Weiß, Farbtemperatur, Dynamik, Kontur, Linien freistellen, Verpixeln. Danach Prägen, Fischauge, Kaleidoskop und Vignette, jeweils mit eigenem Golden-Test.
- **Verflüssigen:** jeder Strich, „Anpassen" und „Zurücksetzen" einzeln rückgängig; nach dem Verlassen ein gemeinsamer Schritt. Pinselkreis sichtbar, Schwung einstellbar, folgt auf Wunsch der Symmetrie.
- **Mehrere Ebenen:** eine Anpassung auf Auswahl oder Gruppe in einem Schritt. Das weicht von Spec 04 („Anpassungen nicht bei Mehrfachauswahl") ab, siehe Offene Fragen.

> **Stand M4-FX-01:** Die sieben ersten Filter sind umgesetzt, Einzelheiten in Spec 07. Anpassungen rechnen auf 16-Bit-Leinwänden in voller Tiefe.

## 7. Hilfswerkzeuge

### 7.1 Formen und Symmetrie (M4-TL-01, M4-TL-02)
- Radial 2–32 Sektoren; mit Spiegelung nur gerade Zahlen. Die Zahl steht bei der Leinwand.
- **Kurven:** ein gehaltener Strich mit mehreren Biegungen wird zu einer glatten Kurve mit wenigen Punkten. Ecken im Strich bleiben Ecken, ein geschlossener Weg wird eine geschlossene Kurve. Griffe laufen gekoppelt, Tippen wechselt zwischen glatt, frei und Ecke.
- Die erkannte Form bleibt in der Leiste wählbar, etwa Kurve, Polylinie oder Ellipse.

> **Stand M4-TL-01:** Umgesetzt. Bei Radial steht im Editor der Zeichenhilfe ein Regler „Segmente". Gespiegelt rastet er auf geraden Zahlen ein, mit Rotationssymmetrie auf jeder; wer zum Spiegeln zurückschaltet, bekommt aus einer ungeraden Zahl die nächste gerade. Gespeichert wird sie im Manifest-Feld `guide.sectors`; fehlt es (ältere Leinwände), gelten 8. Gerade Zahlen zeigen durchgehende Linien, ungerade Strahlen ab dem Ursprung. Die Zahl gilt auch für Lasso-Füllung, QuickShape und gespiegelten ColorDrop. Strich-Aufzeichnungen enthalten jetzt die Zeichenhilfe; die Golden-Szenen `radial_5` (gedreht) und `radial_12` (gespiegelt) laufen mit GLES und Vulkan.

### 7.2 Referenzen (M4-TL-03)
- Bis zu vier Fenster, jedes mit eigenem Zoom, Leinwand oder Bild. Auf kleinen Bildschirmen zu einem schmalen Reiter einklappbar.
- Ablagefläche rund um die Leinwand für Bilder: verschieben, skalieren, drehen, zuschneiden, Deckkraft, sperren. Pipette liest daraus, Export nicht.

### 7.3 Animation (M4-TL-04, M4-TL-05)
- Zwischenbild: Inhalt gleitet und wächst vom einen Frame zum nächsten und blendet über; erneut anwenden verdichtet weiter.
- Frame und Ebene deutlich trennen: „Ebene im Frame hinzufügen" bildet bei Bedarf eine Gruppe.
- Tonspur: eine Audiodatei, Wellenform, Startversatz, Lautstärke, Ausgabe im MP4.

### 7.4 Text (M4-TL-06)
**Lücke:** Schnitt, Farbe und Größe gelten für die ganze Textebene.

- Schrift, Größe, Farbe und Auszeichnung je Zeichenbereich; ohne Markierung gilt die Wahl für das nächste Zeichen.
- Kerning zwischen zwei Zeichen, Grundlinie, Schnitte von dünn bis fett, vertikaler Text, Schreibrichtung rechts nach links.
- Handschrifteingabe von Android im Textfeld. Fehlt eine Schrift beim Öffnen, bleibt das gespeicherte Bild sichtbar, bis jemand den Text ändert.

> **Stand M4-TL-06:** Umgesetzt.
> - **Bereiche:** Schrift, Schnitt, Größe, Farbe, Kursiv, Unterstrichen, Kontur, Großbuchstaben, Laufweite, Grundlinie und Kerning je Zeichenbereich, im Manifest als `runs` neben dem Grundstil. Beim Öffnen ist alles markiert, „Alles" markiert wieder alles. Eingefügtes bekommt den Stil des Zeichens davor bzw. des Ersetzten. Das Eingabefeld zeigt Schrift, Schnitt und Unterstreichung, Farbe und Größe nur die Leinwand.
> - **Für den ganzen Text** gelten Ausrichtung, Zeilenabstand, Schreibrichtung und Vertikal.
> - **Bedienfeld:** zwei Seiten, „Schrift" und „Abstände", damit der Text auch mit Bildschirmtastatur zu sehen bleibt.
> - **Kerning:** Schreibmarke zwischen zwei Zeichen setzen, Regler von −0,5 bis +0,5 em. Der Paarabstand der Schrift bleibt erhalten.
> - **Schnitte:** 100 bis 900. Fehlt einer in der Schrift, nimmt Android den nächstliegenden oder zeichnet ihn fetter.
> - **Richtung:** automatisch (je Absatz, wie bisher), links nach rechts oder rechts nach links. Bei fester Richtung sind „Links" und „Rechts" wörtlich gemeint, der Zeilenanfang wechselt beim Umschalten mit.
> - **Vertikal:** Spalten von rechts nach links. Chinesische, japanische und koreanische Zeichen stehen aufrecht, Satzzeichen in ihrer senkrechten Form, alles andere liegt gedreht. Der Griff unten ändert die Spaltenlänge.
> - **Satz:** Ohne Kerning und vertikal setzt weiter StaticLayout, Textebenen mit einem einzigen Stil sehen daher pixelgleich aus wie zuvor. Kerning und Vertikal übernimmt ein eigener Setzer (`TextSetter`), der waagerecht Umbruch, Zeilenhöhe und Lage von StaticLayout nachbildet; Gerätetests vergleichen beide.
> - **Fehlende Schrift:** Das Bedienfeld nennt sie. Das gespeicherte Bild kehrt auch bei Abbrechen und Rückgängig zurück, solange die Leinwand offen ist. Wird die Schrift wieder importiert, entsteht der Text neu aus ihr.
> - **Handschrift:** bringt das Textfeld von Compose ab Android 14 mit, auf einem Gerät mit Stift noch nicht ausprobiert.
> - **Ältere App-Versionen** zeigen den Grundstil für den ganzen Text und verlieren die Bereiche beim Speichern.
> - **Grenzen:** PSD-Texte mit mehreren Stilen kommen weiter als Bild. Die Kontur zeigt bei variablen Schriften überlappende Teilformen, wie bisher.

### 7.5 3D-Malen (M4-TL-07)
**Lücke:** Spec 08 §8 nennt Metallisch/Rauheit malen, „Durch Netz malen" und USDZ als offen.

- Metallisch und Rauheit als eigene Malkanäle, einzeln oder zusammen mit der Farbe.
- USDZ und USDC lesen, einzelne Teile ausblenden und sperren, Bemalung als 2D-Textur ansehen und einzeln ausgeben, Modell als GLB teilen.
- Drehvideo mit Dauer, Richtung (Kreis oder Schwingen) und Sanftheit.

## 8. Oberfläche

### 8.1 Malfläche frei halten (M4-UI-06)
**Lücke:** Automatisches Vollbild ist in Spec 02 §1.4 offen.

- **Automatisches Vollbild:** Leisten treten während des Strichs zurück, wenn sie die Leinwand verdecken, und kommen nach einstellbarer Pause wieder (Start 0,7 s). Von Hand ausgeblendete Leisten bleiben weg.
- **Panels offen lassen:** Malen neben einem offenen Panel schließt es nicht (Schalter).
- Kameraausschnitt, Statusleiste und Navigationsleiste verdecken keine Bedienelemente; der Schalter „Rand frei halten" gilt für Leinwand und Leisten.
- Zurück-Geste schließt immer das Innerste zuerst: Farbwähler im Panel, Panel, Werkzeug, erst dann die Leinwand.
- Farbe um die Leinwand herum und Größe der Oberfläche (80–130 %) einstellbar; Rückgängig-Hinweise abschaltbar, Fehlermeldungen nie.

> **Stand M4-UI-06:** Alles unter Aktionen › Einstellungen › Oberfläche, gespeichert in `einstellungen.json`.
> - **Automatisches Vollbild** (Standard an, Pause 0,2–3 s): entschieden wird je Leiste (oben, Seite, Zeitleiste unten), ob die Leinwand unter ihr liegt, auch gedreht. Erst eine echte Bewegung löst aus, Tippen und Fingergesten nicht. Eine Leiste, auf der ein Finger liegt (□ halten, Regler), bleibt stehen. Zurückgetretene Leisten nehmen keine Berührung an; tippt nach einem Stiftstrich ein Finger auf ihre Stelle, kommt sie sofort, statt dass er malt.
> - **Panels offen lassen** (Standard aus): gilt für Ebenen, Pinsel, Farbe, Druck und Glättung, Gestensteuerung, Oberfläche und Ebenendeckkraft. Menüs (Aktionen, Kopieren & Einfügen, Ebenenauswahl) schließt weiterhin jede Berührung.
> - **Rand frei halten** (Standard an): Bedienelemente halten immer Abstand zu Ausschnitt und Systemleisten, auch in der Galerie. Ausgeschaltet reicht nur die Leinwand bis an den Bildschirmrand.
> - **Zurück:** innere Ansicht eines Panels, Menü, Panel, Werkzeug, Vollbild, Leinwand (mit Speichern). Ein Werkzeug wird wie beim Werkzeugwechsel übernommen und lässt sich rückgängig machen; Zuschneiden wird verworfen. Schwebendes Farbpanel und Referenzfenster bleiben stehen.
> - **Größe 80–130 %** in Schritten von 5 %, auch für Galerie, Menüs und Dialoge; der Kalibrierungsassistent behält die Systemgröße. Reicht die Höhe nicht, werden die Regler der Seitenleiste kürzer. **Farbe um die Leinwand:** fünf Vorgaben oder die aktuelle Farbe; die 3D-Ansicht behält ihren Hintergrund.
> - Tests: `CanvasSpaceTest` mit simuliertem Kameraausschnitt in Hoch- und Querformat, mit und ohne „Rand frei halten".

### 8.2 Bewegliche Panels (M4-UI-05)
- Ebenen, Pinsel und Farbe zuerst, dann der Rest. Am Griff herausziehen, an Kanten und aneinander einrasten, einklappen, schließen.
- Angedockte Panels machen der Leinwand Platz, ohne dass das Bild springt.
- Lage getrennt für Hoch- und Querformat und als Anteil des Fensters, damit geteilter Bildschirm und Foldables passen. Bis zu zehn benannte Anordnungen, „Zurücksetzen" immer erreichbar.
- Jede Verschiebung geht auch ohne Ziehen (Menü mit Positionen), wegen TalkBack und Einzelfinger-Bedienung.

### 8.3 Smartphone (M4-UI-04)
- Unter 600 dp Breite: Werkzeuge in Daumennähe, Panels als Blatt von unten, während des Strichs tritt alles zurück. Dieselben Funktionen wie auf dem Tablet, keine zweite App.
- Wechsel von selbst nach Fenstergröße, in den Einstellungen festlegbar. Eine Leinwand sieht in beiden Oberflächen gleich aus.

### 8.4 Sprachen (M4-UI-03)
- Sprache je App über die Systemeinstellung (Android 13), darunter in der App. Rechts-nach-links spiegelt Leisten und Panels, nie die Leinwand.
- Namen von Leinwänden, Ebenen und Pinseln, die jemand selbst vergeben hat, werden nicht übersetzt.

### 8.5 Ablageordner (M4-IO-02)
- Geschrieben wird nach einer Ruhepause (Start 10 s) und beim Verlassen, nie mitten im Strich, erst unter Zwischennamen, dann umbenannt.
- Umbenennen der Leinwand benennt die Datei mit um. Gelöscht wird im Ordner nichts.
- Ist der Ordner weg oder die Freigabe entzogen, kommt eine Meldung, die App arbeitet normal weiter.

## 9. Erweiterungen (M4-SET-01, Entwurf)
- Anfang mit Filtern als Datei: Beschreibung mit Reglern und ein geprüftes Programm. Kein Netz, keine Dateien, festes Zeit- und Speicherlimit.
- Neue Erweiterungen starten ausgeschaltet. Hängt oder stürzt eine ab, schaltet die App sie aus und nennt den Grund.
- Ausschalten hinterlässt keine kaputten Leinwände: Pixel bleiben, eigene Daten werden aufgehoben.

## 10. Zurückgestellt
- Desktop- und iPad-Fassung: Atelier bleibt bei Android.
- Pinselbibliotheken, die Standardpinsel anderer Programme nachbilden. Eigene Pinsel entstehen selbst.
- Strichgeräusche, Clipart-Sammlung, Online-Pinseltausch: erst wenn der Bedarf belegt ist.

## Offene Fragen
- [ ] (2026-12-23) Anpassungen auf mehrere Ebenen (§6.2) widersprechen Spec 04. Annahme bis zur Entscheidung: gesperrt lassen, nur Gruppen über Filterebenen.
- [ ] (2026-12-23) Reicht 4 GB RAM als Untergrenze für M4-RD-01, oder soll die App dort die Leinwandgröße begrenzen?
- [ ] (2026-12-23) Kommt die Smartphone-Oberfläche vor oder nach den beweglichen Panels?
