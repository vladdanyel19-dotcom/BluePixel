# DPF Monitor

Aplicație Android + Android Auto pentru VW Passat B8 2.0 TDI (motor CRLB, EA288).
Citește prin adaptorul OBD Bluetooth (ELM327 / Carista) starea filtrului de particule
și valori ale motorului, și le arată pe ecranul mașinii prin Android Auto.

## Ce arată
- Funingine în DPF (g și %), regenerare în curs (cu alertă), km de la ultima regenerare
- Temperatură ulei, lichid de răcire, exterior, admisie
- Presiune turbo, tensiune baterie, turație, nivel rezervor (dacă mașina îl trimite)

## Instalare
1. Descarcă `DpfMonitor.apk` din **Releases → latest** și instaleaz-o.
2. În aplicație alege adaptorul OBD și Bluetooth-ul mașinii.
3. Android Auto: Setări → apasă de 10 ori pe „Versiune” → meniul ⋮ → Setări dezvoltator →
   bifează **Surse necunoscute**. Aplicația apare apoi în lista de aplicații din Android Auto.
4. Xiaomi: la aplicație activează „Pornire automată” și „Baterie: fără restricții”.

## Note tehnice
Adresele UDS (serviciul 0x22, cerere 7E0 / răspuns 7E8) pentru DPF vin din cercetarea comunității
pentru EA288 și se verifică în mașină cu „Testează adresele”.
