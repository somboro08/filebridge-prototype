# FileBridge — prototype Windows + Android

Prototype de transfert de fichiers sans câble entre Windows et Android.

## Expérience

L’interface Windows est organisée en catégories — Images, Vidéos, Audio, Documents, Archives et Autres — avec nombre de fichiers, taille totale, état de session, transferts en cours, boîte d’envoi PC → téléphone, glisser-déposer et historique récent. Android affiche l’appareil connecté, la progression réelle (débit et temps restant), la liste des fichiers proposés par le PC, un historique local et accepte le partage système (`Partager → FileBridge`).

## Réseau et sécurité

La session utilise un token aléatoire de 256 bits, expire après 30 minutes d’inactivité et limite les fichiers à 2 Go. Les transferts sont découpés en morceaux de 1 Mo : ils reprennent automatiquement après une coupure et sont vérifiés par SHA-256 avant d’être renommés depuis `.part`.

La découverte UDP ne transmet plus le token : elle ne renvoie que l’adresse et le nom du PC. Le token reste dans le QR code (scan physique) ou dans l’en-tête `X-FileBridge-Token`, jamais dans l’URL.

Le serveur Windows utilise désormais **Kestrel** : plus rapide que `HttpListener` et sans réservation d’URL ni droits administrateur.

Le protocole prend en charge deux modes :

- `direct-hotspot` : point d’accès temporaire, à privilégier quand le système l’autorise ;
- `same-wifi` : repli sur le réseau Wi‑Fi existant.

Important : Android ne permet pas toujours à une application ordinaire de créer ou supprimer automatiquement un hotspot. En production, FileBridge doit ouvrir le panneau système de point d’accès, guider l’utilisateur et vérifier que le téléphone et le PC sont bien connectés. Il ne faut jamais afficher « réseau sécurisé » tant que cette vérification n’est pas faite.

Le prototype utilise actuellement HTTP sur le réseau local. L’option `usesCleartextTraffic` est activée uniquement pour permettre l’essai local. Avant distribution, il faut remplacer cette option par HTTPS avec un certificat local et un certificat épinglé dans l’application Android.

Le port TCP `47821` doit être autorisé dans le pare-feu Windows pour le profil réseau privé. Le script `scripts/add-firewall-rule.ps1` s’en charge (PowerShell administrateur). Aucune réservation `netsh urlacl` n’est nécessaire avec Kestrel.

## Design

Les maquettes de référence et les règles visuelles sont disponibles dans [`design/README.md`](design/README.md). Les fichiers principaux sont [`design/home-windows.png`](design/home-windows.png), [`design/pairing-windows.png`](design/pairing-windows.png), [`design/transfer-windows.png`](design/transfer-windows.png) et [`design/android-transfer.png`](design/android-transfer.png).

## Appairage sans saisie manuelle

Windows génère un QR code contenant l’adresse de session et le token temporaire. Dans Android, le bouton principal **Scanner le QR code** ouvre le scanner Google Code Scanner et renseigne automatiquement la session. L’application Android propose aussi **Découvrir automatiquement sur le Wi‑Fi** : elle envoie une recherche UDP locale et Windows répond avec son adresse et son nom, sans jamais transmettre le token. La saisie d’adresse et de token reste un mode de secours.

## Compilation

Le projet est configuré pour produire directement :

- `FileBridge.exe` : application Windows autonome, sans MSIX ni runtime séparé ;
- `FileBridge.apk` : application Android (debug ou release signée).

```powershell
# Windows
powershell -ExecutionPolicy Bypass -File scripts/build-exe.ps1

# Android
powershell -ExecutionPolicy Bypass -File scripts/build-apk.ps1 -Variant debug
```

Les résultats sont copiés dans `dist/`. Le guide détaillé (prérequis, signature,
pare-feu, GitHub Actions) se trouve dans [`BUILD.md`](BUILD.md).

La compilation est aussi automatisée sur GitHub Actions : voir
[`.github/workflows/build.yml`](.github/workflows/build.yml).

Le code est une base de prototype et doit encore recevoir HTTPS local avec certificat épinglé avant une distribution publique.
