# Quick Data Toggle

Phone එකේ app එකක් tap කරලා, ඒ app එකේ Mobile Data / Wi-Fi / Background
Data settings page එකට ඉක්මනට යන්න පුළුවන් පොඩි Android app එකක්.

- Pure black background, white letters
- Launcher එකෙන් open කරන්න පුළුවන් හැම app එකම පේනවා
  (Facebook, YouTube වගේ pre-installed system app ත් ඇතුළුව)
- App icon එකත් එක්ක list එක, search එකක් තියෙනවා
- නිතර පාවිච්චි කරන app star එකෙන් pin කරන්න පුළුවන් (උඩටම එනවා)
- All apps / Pinned filter දෙකක් තියෙනවා
- Xiaomi / HyperOS එකේ MIUI app manager page එක කෙලින්ම open වෙනවා,
  අනිත් phone වල standard app-info page එක open වෙනවා

## ඇත්ත limit එක

Android එකෙන් normal app එකකට වෙන app එකක mobile data කෙලින්ම
on/off කරන්න දෙන්නේ නෑ (root / system app එකක් නැතුව). මේ app එකෙන්
කරන්නේ settings හොය හොය යන්නේ නැතුව, එක tap එකෙන් ඒ app එකේ data
settings page එකට යන එකයි. Toggle එක එතනින් දාන්න ඕන.

## GitHub එකෙන් build කරන විදිය

1. GitHub එකේ අලුත් repo එකක් හදන්න (උදා: `Quick-Data-Toggle`).
2. මේ zip එක extract කරලා, ඇතුළේ තියෙන ඔක්කොම files/folders
   (`.github` folder එකත් ඇතුළුව) repo එකේ root එකට upload කරලා commit කරන්න.
   - නැත්නම්: `.github/workflows/build-apk.yml` එක විතරක් මුලින් repo එකට
     දාලා, ඊට පස්සේ `Quick_Data_Toggle.zip` එකම root එකට upload කරන්න.
     Workflow එක zip එක auto extract කරලා build කරනවා.
3. Actions tab එකේ build එක ඉවර වුණාම, `Quick-Data-Toggle-apk`
   artefact එක download කරලා APK එක install කරන්න.

Package: `com.dilee.datatoggle`
