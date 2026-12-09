# Homey Room Sync 1.36.0 – bygg 71 (25.11.2026)
Installer over bygg 70, ikke avinstaller. Samme pakke og signatur.
- Automatisk/Manuell under Innstillinger; tidligere verifisert opt-in videreføres, ellers manuelt inntil eksplisitt aktivering.
- Én unik WorkManager-jobb ca. hver time når nettverk og Android tillater det; ingen egen forgrunnsløkke. Av kansellerer jobben.
- Synkroniser nå i begge moduser; ingen flytting ved Google-link-etterkontroll i manuell modus.
- Bevarer korrekt valgt hjem, entydige eksisterende rom/lys/stikkontakter, maks tre flyttinger per kjøring, beslutninger/ignorering og gjensidig lås mot parallell flytting.
- Viser siste vellykkede synk, siste forsøk, siste automatiske forsøk, neste estimat og status. Delvis og feil teller ikke som full suksess.
- Autentisert HTTPS-rapport om utfall og trigger (ingen enhets-ID/navn), privat kø opptil 48 ved transportfeil; LinuxServer separat sync-runs.json (1000 siste) og vanlig rapportliste.
- Verifikasjon: Gradle BUILD SUCCESSFUL, 39/39 Android-enhetstester, 15/15 Python-tester inkl. validering av nye rapporter. Samme signeringssertifikat SHA1 a9efd8b4c67049af0bc06700e996e1f916c775b9. Dashboard restartet og aktiv.
- Flyttefunksjonen ble faktisk verifisert 22.11 (to AUTO_SYNC_VERIFIED), men bygg71 er ikke installert eller instrumentert på Samsung herfra. Faktisk periodisk bakgrunnskjøring avventes; Android kan utsette kontrollen. Ingen rom ble endret av byggingen.
