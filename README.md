# FileBridge — prototype Windows + Android

Prototype de transfert de fichiers sans câble entre Windows et Android.

## Expérience

L’interface Windows est organisée en catégories — Images, Vidéos, Audio, Documents, Archives et Autres — avec nombre de fichiers, taille totale, état de session et progression. Android affiche également un état de chargement, une barre de progression et les erreurs de connexion.

## Réseau et sécurité

La session utilise un token aléatoire temporaire, expire après 10 minutes et limite les fichiers à 2 Go. Les téléchargements incomplets restent en `.part` puis sont renommés uniquement après succès.

Le protocole prend en charge deux modes :

- `direct-hotspot` : point d’accès temporaire, à privilégier quand le système l’autorise ;
- `same-wifi` : repli sur le réseau Wi‑Fi existant.

Important : Android ne permet pas toujours à une application ordinaire de créer ou supprimer automatiquement un hotspot. En production, FileBridge doit ouvrir le panneau système de point d’accès, guider l’utilisateur et vérifier que le téléphone et le PC sont bien connectés. Il ne faut jamais afficher « réseau sécurisé » tant que cette vérification n’est pas faite.

Le prototype utilise actuellement HTTP sur le réseau local. L’option `usesCleartextTraffic` est activée uniquement pour permettre l’essai local. Avant distribution, il faut remplacer cette option par HTTPS avec un certificat local et un certificat épinglé dans l’application Android. Le token est maintenant généré avec 256 bits d’entropie et expire avec la session.

Selon la configuration Windows, `HttpListener` peut demander une réservation d’URL. Une installation administrateur peut préparer l’accès avec une commande de type `netsh http add urlacl url=http://+:47821/ user=PC\\Utilisateur`, en remplaçant le compte par celui qui lancera l’application. L’installeur final devra automatiser cette étape et la supprimer à la désinstallation.

## Design

Les maquettes de référence et les règles visuelles sont disponibles dans [`design/README.md`](design/README.md). Les fichiers principaux sont [`design/home-windows.png`](design/home-windows.png), [`design/pairing-windows.png`](design/pairing-windows.png), [`design/transfer-windows.png`](design/transfer-windows.png) et [`design/android-transfer.png`](design/android-transfer.png).

## Appairage sans saisie manuelle

Windows génère maintenant un QR code contenant l’adresse de session et le token temporaire. Dans Android, le bouton principal **Scanner le QR code du PC** ouvre le scanner Google Code Scanner et renseigne automatiquement la session. L’application Android propose aussi **Découvrir un PC sur le Wi‑Fi** : elle envoie une recherche UDP locale et Windows répond avec l’offre FileBridge. La saisie d’adresse et de token reste uniquement un mode de secours.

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
réservation `netsh`, GitHub Actions) se trouve dans [`BUILD.md`](BUILD.md).

La compilation est aussi automatisée sur GitHub Actions : voir
[`.github/workflows/build.yml`](.github/workflows/build.yml).

Le code est une base de prototype et doit encore recevoir HTTPS local avec certificat épinglé avant une distribution publique.
