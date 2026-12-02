# FileBridge — Roadmap produit

Objectif : passer du prototype à une vraie application locale rapide, fiable et
agréable, entre Windows et Android, sans cloud.

## Statut (02/12/2026)

- [x] **Phase 0** — correctifs critiques : fuite du token dans la découverte
  supprimée, token uniquement en en-tête/QR, nettoyage `.part`.
- [x] **Phase 1** — moteur de transfert : Kestrel, morceaux de 1 Mo, reprise par
  offset, SHA-256, boîte d'envoi PC → téléphone, protocole v2.
- [~] **Phase 2** — UX : glisser-déposer et historique côté Windows, historique
  local et partage système côté Android. Reste : notifications, thème clair,
  aperçus d'images.
- [ ] **Phase 3** — HTTPS local avec certificat épinglé, appairage avec
  confirmation Windows.
- [ ] **Phase 4** — installateur Windows, signature, mise à jour automatique.

---

## 1. Audit rapide de l'existant

| Domaine | Aujourd'hui | Limite |
| --- | --- | --- |
| UI Windows | Maquette WinUI statique, code-behind | Pas de file d'attente, pas d'envoi PC → téléphone, pas de glisser-déposer |
| UI Android | Une seule `Activity`, UI construite à la main | Pas de liste de transferts, pas d'historique, pas de partage système |
| Transfert | HTTP 1.1, un fichier à la fois | Pas de reprise, pas de parallélisme, pas de vérification d'intégrité |
| Appairage | QR code + découverte UDP | **La découverte renvoie le token à n'importe qui sur le réseau** |
| Sécurité | HTTP en clair, token parfois dans l'URL | Interceptable sur le Wi-Fi, token visible dans les logs |
| Performance | Streaming basique, buffers 64 Ko | Débit non optimisé, pas de mesure réelle, interface parfois bloquée |
| Packaging | EXE portable + APK debug | Pas d'installateur, pas de signature, pas de mise à jour |

### ⚠️ Point critique à corriger en premier

`StartDiscoveryResponder` répond `FILEBRIDGE_OFFER|<url>?token=<token>` à toute
personne qui diffuse `FILEBRIDGE_DISCOVER` sur le réseau local. Un appareil
malveillant sur le même Wi-Fi peut donc récupérer le token et accéder aux
fichiers.

**Correctif** : la découverte ne doit renvoyer que le nom du PC et son IP. Le
token ne doit être transmis qu'après confirmation explicite sur Windows (ou via
le QR code scanné physiquement).

---

## 2. Vision

> « Le AirDrop local entre Windows et Android : rapide, privé, fiable, sans
> compte et sans cloud. »

Trois piliers :

1. **Rapide** : 50–100 Mo/s sur Wi-Fi 5/6, transferts parallèles, reprise après
   coupure.
2. **Fiable** : vérification SHA-256, file d'attente, historique, reconnexion
   automatique.
3. **Simple** : appairage en un scan, glisser-déposer, notifications, partage
   depuis n'importe quelle app Android.

---

## 3. Architecture cible

### Windows
```
FileBridge.Windows (WinUI 3, MVVM)
  ├─ FileBridge.Core
  │    ├─ TransferEngine (file d'attente, parallélisme, reprise)
  │    ├─ Protocol (v2, JSON + chunks)
  │    ├─ PairingService (QR, confirmation, sessions)
  │    ├─ DiscoveryService (UDP, sans fuite de token)
  │    └─ HistoryStore (SQLite)
  └─ FileBridge.Server (Kestrel, HTTP/2, HTTPS local)
```

- Remplacer `HttpListener` par **Kestrel** : plus rapide, pas besoin
  d'administrateur ni de `netsh urlacl`.
- Passer le code-behind en **MVVM** (`CommunityToolkit.Mvvm`).
- Base locale **SQLite** pour l'historique et les transferts repris.

### Android
```
MainActivity / Compose
  ├─ TransferRepository
  ├─ TransferService (foreground service)
  ├─ HistoryDao (Room / SQLite)
  └─ PairingScanner (ML Kit)
```

- UI en **Jetpack Compose** (ou RecyclerView + ViewModel).
- **Foreground service** pour que les transferts continuent en arrière-plan.
- Intégration **partage Android** (`ACTION_SEND`) : envoyer un fichier depuis
  Photos, Files, WhatsApp, etc.
- Notifications de progression.

---

## 4. Protocole v2 (esquisse)

| Route | Rôle |
| --- | --- |
| `GET /api/v2/info` | Version, capacités, nom du PC |
| `POST /api/v2/pair` | Demande d'appairage (confirmée sur Windows) |
| `GET /api/v2/files` | Liste paginée |
| `POST /api/v2/transfers` | Créer un transfert (nom, taille, SHA-256) |
| `PUT /api/v2/transfers/{id}/chunks/{n}` | Envoyer un chunk (reprise) |
| `GET /api/v2/transfers/{id}` | État du transfert |
| `WS /api/v2/events` | Progression, file d'attente, erreurs |

- Chunks de **1–4 Mo**, **4 à 8 en parallèle**.
- **SHA-256** vérifié à la fin.
- **Content-Range** pour reprendre après coupure.
- **Bidirectionnel** : Windows peut aussi envoyer vers Android.
- Token uniquement en en-tête `Authorization: Bearer`, jamais en URL.

---

## 5. Objectifs mesurables

| Indicateur | Cible |
| --- | --- |
| Débit Wi-Fi 5 | ≥ 40 Mo/s |
| Débit Wi-Fi 6 | ≥ 80 Mo/s |
| Appairage | < 10 s |
| Reprise après coupure | automatique, sans perte |
| Mémoire (1 Go transféré) | < 150 Mo |
| Fichier corrompu | 0 (vérif SHA-256) |
| Plantages | 0 sur le parcours principal |

---

## 6. Phases de développement

### Phase 0 — Correctifs critiques (rapide)
- Corriger la fuite du token dans la découverte UDP.
- Token en en-tête uniquement.
- Nettoyer les fichiers `.part` orphelins.
- Ajouter un `.gitignore` propre (fait).

### Phase 1 — Moteur de transfert
- Extraire le serveur de `MainWindow` dans un projet dédié.
- File d'attente + transferts parallèles.
- Reprise par chunks + SHA-256.
- Transfert **PC → téléphone**.
- Tests unitaires du protocole.

### Phase 2 — Expérience utilisateur
- Windows : glisser-déposer, liste des transferts, progression, historique.
- Android : liste des transferts, historique, partage système, notifications.
- Recherche, catégories, aperçus d'images.
- Thème clair/sombre.

### Phase 3 — Sécurité
- HTTPS local avec certificat auto-signé épinglé à l'appairage.
- Appairage avec confirmation Windows (code à 6 chiffres).
- Découverte chiffrée/limitée.
- Limitation de débit et protection anti-bruteforce.

### Phase 4 — Finition
- Installateur Windows (Inno Setup ou WiX).
- Signature du binaire et de l'APK.
- Mise à jour automatique.
- Tests de charge et documentation utilisateur.

---

## 7. Quick wins (première itération)

1. Supprimer le token de la réponse de découverte UDP.
2. Filtrer l'IP locale pour éviter les adaptateurs virtuels.
3. Ajouter un bouton « Envoyer vers le téléphone » côté Windows.
4. Ajouter le partage Android (`ACTION_SEND`) vers FileBridge.
5. Afficher la vitesse réelle et le temps restant.
6. Vérifier l'intégrité SHA-256 à la fin de chaque transfert.

---

## 8. Qualité

- Tests unitaires : protocole, nommage des fichiers, reprise.
- Test d'intégration : transfert de 1 Go entre deux processus.
- CI : build EXE + APK à chaque commit (déjà en place).
- Benchmarks reproductibles (taille, débit, mémoire).
