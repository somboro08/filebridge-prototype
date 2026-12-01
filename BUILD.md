# Guide de compilation — FileBridge

Ce document décrit comment produire les deux livrables :

- `FileBridge.exe` — application Windows autonome (WinUI 3, .NET 8) ;
- `FileBridge.apk` — application Android (Kotlin, minSdk 26 / targetSdk 35).

---

## 1. Prérequis

### Windows

- Windows 10/11 x64
- [.NET 8 SDK](https://dotnet.microsoft.com/download/dotnet/8.0)
- Windows SDK 10.0.19041 ou plus récent (installé avec Visual Studio ou les Build Tools)

### Android

- JDK 17 (`JAVA_HOME` doit pointer dessus)
- Android SDK avec `platforms;android-35` et `build-tools;35.0.1`
- Le SDK est détecté via `local.properties` ou la variable `ANDROID_HOME`

---

## 2. Compiler l'EXE Windows

Depuis la racine du dépôt :

```powershell
powershell -ExecutionPolicy Bypass -File scripts/build-exe.ps1
```

Le résultat est copié dans :

```
dist/windows-x64/
```

Lancez ensuite `dist/windows-x64/FileBridge.exe`.

L'application est **non empaquetée** (`WindowsPackageType=None`) et **autonome**
(`WindowsAppSDKSelfContained=true`), donc elle ne nécessite ni installation MSIX
ni runtime Windows App SDK séparé.

### Installer l'EXE (portable)

Il n'y a pas de programme d'installation : l'application est portable.

1. Téléchargez l'artefact `FileBridge-windows-x64` depuis GitHub Actions.
2. Dézippez-le **entièrement** (ne lancez pas l'exe depuis l'intérieur du zip).
3. Copiez le dossier vers un emplacement permanent, par exemple :
   `C:\Users\<vous>\AppData\Local\FileBridge`
4. Lancez `FileBridge.exe`.
5. Au premier lancement, Windows SmartScreen peut afficher un avertissement :
   cliquez sur **Informations complémentaires → Exécuter quand même**
   (l'exe n'est pas signé numériquement).

Le dossier contient l'exe et toutes les DLL nécessaires : ne déplacez pas
`FileBridge.exe` seul.

Les fichiers reçus sont enregistrés dans :
`Documents\FileBridge\Transfers`.

### Port 47821 et droits

`HttpListener` utilise `http://+:47821/`. Selon la configuration de Windows, une
réservation d'URL peut être nécessaire. Si l'application affiche « Accès refusé
au port 47821 », exécutez une fois, dans un PowerShell **administrateur** :

```powershell
powershell -ExecutionPolicy Bypass -File scripts/add-urlacl.ps1
```

Pour autoriser le téléphone à joindre le PC sur le réseau local, ajoutez aussi
la règle de pare-feu (PowerShell **administrateur**) :

```powershell
powershell -ExecutionPolicy Bypass -File scripts/add-firewall-rule.ps1
```

Pour retirer la réservation et la règle :

```powershell
powershell -ExecutionPolicy Bypass -File scripts/remove-urlacl.ps1
powershell -ExecutionPolicy Bypass -File scripts/remove-firewall-rule.ps1
```

---

## 3. Compiler l'APK Android

Depuis la racine du dépôt :

```powershell
# APK de test (signé avec la clé debug)
powershell -ExecutionPolicy Bypass -File scripts/build-apk.ps1 -Variant debug

# APK release (nécessite un keystore, voir plus bas)
powershell -ExecutionPolicy Bypass -File scripts/build-apk.ps1 -Variant release
```

Les APK sont copiés dans :

```
dist/android/
```

### Signer la version release

1. Créez un keystore (une seule fois) :

```powershell
powershell -ExecutionPolicy Bypass -File scripts/create-keystore.ps1
```

Cela génère :

- `android/filebridge-release.jks` (le keystore) ;
- `android/keystore.properties` (les mots de passe).

Ces deux fichiers sont ignorés par Git. **Ne les committez jamais.**

2. Compilez :

```powershell
powershell -ExecutionPolicy Bypass -File scripts/build-apk.ps1 -Variant release
```

Si `keystore.properties` est absent, `assembleRelease` produit un APK non signé
(`app-release-unsigned.apk`), non installable tel quel.

---

## 4. Compilation automatique sur GitHub Actions

Le workflow [`.github/workflows/build.yml`](.github/workflows/build.yml) compile
les deux plateformes à chaque `push` sur `main`/`master`, à chaque pull request,
ou manuellement via **Actions → Build Windows EXE and Android APK → Run workflow**.

| Job | Runner | Résultat |
| --- | --- | --- |
| `windows-exe` | `windows-latest` | `FileBridge-windows-x64` (dossier publié) |
| `android-apk` | `ubuntu-latest` | `FileBridge-android-debug` (`app-debug.apk`) |

Les artefacts sont téléchargeables depuis l'onglet **Actions** du dépôt.

### Signature release dans la CI (optionnelle)

Ajoutez ces secrets dans **Settings → Secrets and variables → Actions** :

| Secret | Valeur |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | keystore encodé en base64 |
| `ANDROID_KEYSTORE_PASSWORD` | mot de passe du keystore |
| `ANDROID_KEY_ALIAS` | alias de la clé |
| `ANDROID_KEY_PASSWORD` | mot de passe de la clé |

Pour encoder le keystore en base64 (PowerShell) :

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("android/filebridge-release.jks")) | Set-Clipboard
```

Si ces secrets sont présents, le job produit aussi `FileBridge-android-release`.

---

## 5. Notes de sécurité

Le prototype utilise HTTP en clair sur le réseau local (`usesCleartextTraffic=true`).
Avant une distribution publique, remplacez-le par HTTPS local avec certificat
épinglé, comme décrit dans `README.md`.
