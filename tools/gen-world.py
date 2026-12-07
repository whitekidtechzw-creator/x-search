#!/usr/bin/env python3
"""Builds web/world.json: the offline "country card" data bundled in the app.
Names, currencies, languages, regions and time zones come from Unicode CLDR (via the Babel package: pip install babel).
Capitals and calling codes are written below by hand (only where certain; a missing value is simply not shown).
Run:  python3 tools/gen-world.py   (then rebuild the APK)"""
import json, os, re, unicodedata
from babel import Locale
from babel.core import get_global
from babel.numbers import get_territory_currencies, get_currency_name, get_currency_symbol
from babel.languages import get_territory_language_info

# code: (capital, calling code)
CAP = {
'DZ':('Algiers','213'),'AO':('Luanda','244'),'BJ':('Porto-Novo','229'),'BW':('Gaborone','267'),'BF':('Ouagadougou','226'),'BI':('Gitega','257'),
'CV':('Praia','238'),'CM':('Yaoundé','237'),'CF':('Bangui','236'),'TD':("N'Djamena",'235'),'KM':('Moroni','269'),'CG':('Brazzaville','242'),
'CD':('Kinshasa','243'),'CI':('Yamoussoukro','225'),'DJ':('Djibouti','253'),'EG':('Cairo','20'),'GQ':('Malabo','240'),'ER':('Asmara','291'),
'SZ':('Mbabane','268'),'ET':('Addis Ababa','251'),'GA':('Libreville','241'),'GM':('Banjul','220'),'GH':('Accra','233'),'GN':('Conakry','224'),
'GW':('Bissau','245'),'KE':('Nairobi','254'),'LS':('Maseru','266'),'LR':('Monrovia','231'),'LY':('Tripoli','218'),'MG':('Antananarivo','261'),
'MW':('Lilongwe','265'),'ML':('Bamako','223'),'MR':('Nouakchott','222'),'MU':('Port Louis','230'),'MA':('Rabat','212'),'MZ':('Maputo','258'),
'NA':('Windhoek','264'),'NE':('Niamey','227'),'NG':('Abuja','234'),'RW':('Kigali','250'),'ST':('São Tomé','239'),'SN':('Dakar','221'),
'SC':('Victoria','248'),'SL':('Freetown','232'),'SO':('Mogadishu','252'),'ZA':('Pretoria (executive), Cape Town (legislative), Bloemfontein (judicial)','27'),
'SS':('Juba','211'),'SD':('Khartoum','249'),'TZ':('Dodoma','255'),'TG':('Lomé','228'),'TN':('Tunis','216'),'UG':('Kampala','256'),
'ZM':('Lusaka','260'),'ZW':('Harare','263'),
'AF':('Kabul','93'),'AM':('Yerevan','374'),'AZ':('Baku','994'),'BH':('Manama','973'),'BD':('Dhaka','880'),'BT':('Thimphu','975'),
'BN':('Bandar Seri Begawan','673'),'KH':('Phnom Penh','855'),'CN':('Beijing','86'),'CY':('Nicosia','357'),'GE':('Tbilisi','995'),'IN':('New Delhi','91'),
'ID':('Jakarta','62'),'IR':('Tehran','98'),'IQ':('Baghdad','964'),'IL':('Jerusalem (status disputed)','972'),'JP':('Tokyo','81'),'JO':('Amman','962'),
'KZ':('Astana','7'),'KW':('Kuwait City','965'),'KG':('Bishkek','996'),'LA':('Vientiane','856'),'LB':('Beirut','961'),'MY':('Kuala Lumpur','60'),
'MV':('Malé','960'),'MN':('Ulaanbaatar','976'),'MM':('Naypyidaw','95'),'NP':('Kathmandu','977'),'KP':('Pyongyang','850'),'OM':('Muscat','968'),
'PK':('Islamabad','92'),'PH':('Manila','63'),'QA':('Doha','974'),'SA':('Riyadh','966'),'SG':('Singapore','65'),'KR':('Seoul','82'),
'LK':('Sri Jayawardenepura Kotte (official), Colombo (commercial)','94'),'SY':('Damascus','963'),'TW':('Taipei','886'),'TJ':('Dushanbe','992'),
'TH':('Bangkok','66'),'TL':('Dili','670'),'TR':('Ankara','90'),'TM':('Ashgabat','993'),'AE':('Abu Dhabi','971'),'UZ':('Tashkent','998'),
'VN':('Hanoi','84'),'YE':("Sana'a",'967'),'PS':(None,'970'),
'AL':('Tirana','355'),'AD':('Andorra la Vella','376'),'AT':('Vienna','43'),'BY':('Minsk','375'),'BE':('Brussels','32'),'BA':('Sarajevo','387'),
'BG':('Sofia','359'),'HR':('Zagreb','385'),'CZ':('Prague','420'),'DK':('Copenhagen','45'),'EE':('Tallinn','372'),'FI':('Helsinki','358'),
'FR':('Paris','33'),'DE':('Berlin','49'),'GR':('Athens','30'),'HU':('Budapest','36'),'IS':('Reykjavík','354'),'IE':('Dublin','353'),
'IT':('Rome','39'),'XK':('Pristina','383'),'LV':('Riga','371'),'LI':('Vaduz','423'),'LT':('Vilnius','370'),'LU':('Luxembourg','352'),
'MT':('Valletta','356'),'MD':('Chișinău','373'),'MC':('Monaco','377'),'ME':('Podgorica','382'),'NL':('Amsterdam','31'),'MK':('Skopje','389'),
'NO':('Oslo','47'),'PL':('Warsaw','48'),'PT':('Lisbon','351'),'RO':('Bucharest','40'),'RU':('Moscow','7'),'SM':('San Marino','378'),
'RS':('Belgrade','381'),'SK':('Bratislava','421'),'SI':('Ljubljana','386'),'ES':('Madrid','34'),'SE':('Stockholm','46'),'CH':('Bern','41'),
'UA':('Kyiv','380'),'GB':('London','44'),'VA':('Vatican City','39'),
'AG':("St. John's",'1'),'AR':('Buenos Aires','54'),'BS':('Nassau','1'),'BB':('Bridgetown','1'),'BZ':('Belmopan','501'),
'BO':('Sucre (constitutional), La Paz (seat of government)','591'),'BR':('Brasília','55'),'CA':('Ottawa','1'),'CL':('Santiago','56'),
'CO':('Bogotá','57'),'CR':('San José','506'),'CU':('Havana','53'),'DM':('Roseau','1'),'DO':('Santo Domingo','1'),'EC':('Quito','593'),
'SV':('San Salvador','503'),'GD':("St. George's",'1'),'GT':('Guatemala City','502'),'GY':('Georgetown','592'),'HT':('Port-au-Prince','509'),
'HN':('Tegucigalpa','504'),'JM':('Kingston','1'),'MX':('Mexico City','52'),'NI':('Managua','505'),'PA':('Panama City','507'),
'PY':('Asunción','595'),'PE':('Lima','51'),'KN':('Basseterre','1'),'LC':('Castries','1'),'VC':('Kingstown','1'),'SR':('Paramaribo','597'),
'TT':('Port of Spain','1'),'US':('Washington, D.C.','1'),'UY':('Montevideo','598'),'VE':('Caracas','58'),
'AU':('Canberra','61'),'FJ':('Suva','679'),'KI':('Tarawa','686'),'MH':('Majuro','692'),'FM':('Palikir','691'),'NR':('Yaren (de facto)','674'),
'NZ':('Wellington','64'),'PW':('Ngerulmud','680'),'PG':('Port Moresby','675'),'WS':('Apia','685'),'SB':('Honiara','677'),'TO':("Nukuʻalofa",'676'),
'TV':('Funafuti','688'),'VU':('Port Vila','678'),
'HK':('Hong Kong','852'),'MO':('Macao','853'),'PR':('San Juan','1'),'GL':('Nuuk','299'),'FO':('Tórshavn','298'),'GI':('Gibraltar','350'),
'JE':('St Helier','44'),'GG':('St Peter Port','44'),'IM':('Douglas','44'),'NC':('Nouméa','687'),'PF':('Papeete','689'),'BM':('Hamilton','1'),
'KY':('George Town','1'),'CW':('Willemstad','599'),'AW':('Oranjestad','297'),'GU':('Hagåtña','1'),'RE':('Saint-Denis','262'),
'MQ':('Fort-de-France','596'),'GP':('Basse-Terre','590'),'GF':('Cayenne','594'),'VG':('Road Town','1'),'AI':('The Valley','1'),
}
# names in these languages are also searchable ("allemagne", "alemania", "deutschland"...)
LANGS = ['fr','es','pt','de','it','nl','ar','sw','zu','af','sn','tr','ru','zh','hi','ja','ko','id']
SKIP = {'ZZ','EU','UN','EZ','QO','XA','XB','AC','CP','DG','EA','IC','TA','AQ','BV','HM','TF','GS','UM','SJ','BL','MF','SX','BQ','AX'}
en = Locale('en')
codes = sorted(c for c in en.territories if re.fullmatch(r'[A-Z]{2}', c) and c not in SKIP)
contain = get_global('territory_containment')
zones = {}
for tz, terr in get_global('zone_territories').items():
    zones.setdefault(terr, []).append(tz)
REGION = {'002': 'Africa', '019': 'Americas', '142': 'Asia', '150': 'Europe', '009': 'Oceania'}
SUB = {k: en.territories[k] for k in ['014','017','018','011','029','013','005','021','143','030','034','035','145','151','154','155','039','053','054','057','061','199'] if k in en.territories}
# CLDR's grouping table is not always shipped with Babel, so the continent comes from the time-zone names of the country
TZ_CONT = {'Africa': 'Africa', 'America': 'Americas', 'Asia': 'Asia', 'Europe': 'Europe', 'Australia': 'Oceania', 'Pacific': 'Oceania'}
OVER = {'IS': 'Europe', 'FO': 'Europe', 'CV': 'Africa', 'SH': 'Africa', 'BM': 'Americas', 'FK': 'Americas', 'GS': 'Americas', 'MV': 'Asia',
        'MU': 'Africa', 'RE': 'Africa', 'MG': 'Africa', 'KM': 'Africa', 'YT': 'Africa', 'SC': 'Africa', 'IO': 'Asia', 'CX': 'Asia', 'CC': 'Asia',
        'TF': 'Antarctica', 'AQ': 'Antarctica', 'XK': 'Europe', 'CQ': 'Europe'}
def region_of(c):
    if c in OVER: return OVER[c], ''
    found = []
    for tz in zones.get(c, []):
        k = TZ_CONT.get(tz.split('/')[0])
        if k and k not in found: found.append(k)
    if 'Americas' in found and 'Oceania' in found: found.remove('Oceania')   # Hawaii, Galapagos, Easter Island
    return ' / '.join(found), ''
def strip(s): return unicodedata.normalize('NFKD', s).encode('ascii', 'ignore').decode().lower().strip()
loc = {l: Locale(l) for l in LANGS}
out = []
for c in codes:
    name = en.territories[c]
    cur = []
    try:
        for k in get_territory_currencies(c)[:2]:
            sy = get_currency_symbol(k, locale='en')
            cur.append({'code': k, 'name': get_currency_name(k, locale='en'), **({'sym': sy} if sy != k else {})})
    except Exception: pass
    info = get_territory_language_info(c) if c in get_global('territory_languages') else {}
    langs = sorted(info.items(), key=lambda kv: -(kv[1].get('population_percent') or 0))
    L = []
    for code, v in langs[:5]:
        n = en.languages.get(code) or en.languages.get(code.split('_')[0])
        if n and (v.get('population_percent') or 0) >= 3: L.append({'n': n, 'p': round(v.get('population_percent') or 0)})
    top, sub = region_of(c)
    cap, call = CAP.get(c, (None, None))
    alt = []
    for l, lo in loc.items():
        t = lo.territories.get(c)
        if t and strip(t) != strip(name) and t not in alt: alt.append(t)
    flag = ''.join(chr(0x1F1E6 + ord(ch) - 65) for ch in c)
    o = {'c': c, 'n': name, 'f': flag, 'r': top, 's': sub, 'a': alt[:12]}
    if cap: o['cap'] = cap
    if call: o['tel'] = '+' + call
    if cur: o['cur'] = cur
    if L: o['lang'] = L
    if zones.get(c): o['tz'] = sorted(zones[c])[:8]
    out.append(o)
path = os.path.join(os.path.dirname(__file__), '..', 'web', 'world.json')
with open(path, 'w', encoding='utf-8') as f: json.dump(out, f, ensure_ascii=False, separators=(',', ':'))
print(len(out), 'countries,', os.path.getsize(path) // 1024, 'KB ->', os.path.abspath(path))
