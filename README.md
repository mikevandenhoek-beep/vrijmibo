# Vrijmibo

Borrelplanner voor de familie. Online: https://mikevandenhoek-beep.github.io/vrijmibo/

- Volgende borrel met datum, tijd, locatie en host; iedereen is standaard aangemeld en meldt zich met één tik af.
- Host rouleert automatisch; frequentie (elke 1–4 weken), dag, tijd en standaardlocatie instelbaar.
- Extra borrels en agendapunten; borrel in je eigen agenda zetten (Apple/Outlook .ics, Google, Android-agenda).
- Delen met één uitnodigingslink (WhatsApp-knop of QR-code). De link bevat de groepscode; zonder link zie je geen planning.
- Werkt als app op het beginscherm (PWA, ook iPhone) en als Android-APK (`android/`).

## Techniek
- Eén pagina (`index.html`), geen build-stap. Opslag in Firebase Firestore onder `groups/{groepscode}/…`
  (`settings/main`, `members/*`, `events/*`, `absences/{eventKey}__{memberId}`); zonder koppeling lokaal op het toestel.
- `firebase.js` is een esbuild-bundel van npm `firebase` (app + firestore). `qrcode.js` = qrcode-generator (MIT).
- Firestore-regels: alleen `groups/{group}/**` is lees- en schrijfbaar.
