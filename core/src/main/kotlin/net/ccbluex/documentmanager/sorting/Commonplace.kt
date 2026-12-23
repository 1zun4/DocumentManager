package net.ccbluex.documentmanager.sorting

private val commonplace: Set<String> =
    """
    rechnung rechnungen rechnungskopie angebot auftrag auftrage bestellung bestellungen lieferung lieferschein gutschrift
    mahnung bescheid bescheinigung bestatigung vertrag vertrage vertragsunterlagen vertragsdaten vereinbarung kundigung
    urkunde zeugnis antrag formular merkblatt broschure information informationen hinweis hinweise mitteilung schreiben
    brief nachricht anschreiben deckblatt ubersicht zusammenfassung aufstellung abrechnung beleg quittung kassenbon
    protokoll anlage anlagen anhang kopie original duplikat exemplar kundenexemplar ausfertigung zweitschrift vertraulich
    personlich einschreiben eilt wichtig dringend zustellung boten postfach porto entgelt bezahlt beschreibung bezeichnung
    artikel position positionen menge anzahl einheit einzelpreis gesamtpreis preis preise betrag summe gesamt
    gesamtbetrag netto brutto mehrwertsteuer umsatzsteuer steuer datum uhrzeit zeitraum leistung leistungen nummer seite
    konto kontonummer bankverbindung zahlung zahlungsart verwendungszweck kunde kunden kundin kundennummer
    rechnungsnummer rechnungsdatum bestellnummer auftragsnummer vertragsnummer lieferdatum leistungsdatum falligkeit
    ansprechpartner kontakt telefon telefax mobil fax email internet adresse anschrift absender empfanger name vorname
    nachname strasse ort land geburtsdatum unterschrift stempel allgemeine geschaftsbedingungen bedingungen agb datenschutz
    widerruf widerrufsbelehrung impressum sehr geehrte damen herren kundenservice kundenbetreuung kundencenter
    kundenzentrum service hotline support beratung verkauf einkauf versand lager abteilung team zentrale filiale
    geschaftsfuhrung vorstand aufsichtsrat vorsitzender registergericht handelsregister steuernummer bankleitzahl tarif
    laufzeit beginn ende ablauf garantie gewahrleistung ruckgabe umtausch reklamation unterlagen dokument dokumente
    bankverbindungen buchhaltung rechnungsadresse lieferadresse wohnort frau herrn herr familie firma ihre ihr ihrer
    unsere unser neue neuer alle weitere zur zum bei mit von per durch nach vor aus auf im am an in
    invoice invoices receipt order orders confirmation details detail summary statement terms conditions agreement contract
    policy privacy notice information document documents copy description item items quantity qty unit price amount total
    subtotal tax vat discount shipping delivery payment method date due number page customer client account bill ship
    address phone website help contact services overview product products thank you your our dear regards important
    confidential personal use from with
    facture commande conditions generales vente quantite prix unitaire montant numero tva livraison paiement merci client
    factura pedido confirmacion condiciones descripcion cantidad precio importe fecha pagina cliente direccion entrega
    pago iva factuur bestelling bevestiging voorwaarden omschrijving aantal prijs bedrag totaal klant adres levering
    betaling btw fattura ordine conferma condizioni descrizione quantita prezzo importo totale indirizzo consegna
    pagamento faktura zamowienie
    deutschland germany allemagne duitsland alemania germania osterreich austria schweiz switzerland suisse svizzera
    frankreich france italien italy italia spanien spain espana niederlande netherlands nederland belgien belgium
    belgique belgie luxemburg luxembourg danemark denmark schweden sweden norwegen norway finnland finland polen poland
    polska tschechien ungarn irland ireland grossbritannien england schottland united kingdom states usa america china
    japan turkei turkey griechenland portugal europa europe
    bgb hgb stgb ustg estg vvg tkg dsgvo gdpr absatz satz paragraph
    """
        .split(Regex("""\s+"""))
        .toSet()

private val law =
    Regex(
        """(gesetz|gesetzes|gesetzbuch|verordnung|richtlinie|ordnung|recht|hinweise|bedingungen|ubersicht|""" +
            """unterlagen)$"""
    )

/** @agent claude-opus-5-6 */
internal fun isCommonplace(word: String): Boolean = word in commonplace || law.containsMatchIn(word)
