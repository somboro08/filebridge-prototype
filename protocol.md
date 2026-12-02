# FileBridge local protocol (v2)

Base URL : `http://<ip-du-pc>:47821`
Découverte UDP : port `47822`

## Sécurité

- Le token de session (32 octets aléatoires) est transmis uniquement via
  l'en-tête `X-FileBridge-Token`, ou via le QR code scanné physiquement. Il
  n'apparaît jamais dans l'URL.
- La découverte UDP ne renvoie jamais le token : uniquement l'URL et le nom du PC.
- La session expire après 30 minutes d'inactivité et est prolongée à chaque
  requête authentifiée.
- Les fichiers sont limités à 2 Go.

## Découverte locale

Android diffuse `FILEBRIDGE_DISCOVER` en UDP sur le port `47822`.
Windows répond :

```text
FILEBRIDGE_OFFER|http://192.168.1.10:47821|NOM-DU-PC
```

Android peut préremplir l'adresse, mais doit scanner le QR code pour obtenir le
token.

## Appairage

QR code :

```text
filebridge://pair?url=http%3A%2F%2F192.168.1.10%3A47821&token=<token>&name=NOM-DU-PC
```

## Endpoints

| Méthode | Route | Auth | Rôle |
|---|---|---|---|
| GET | `/api/v2/info` | non | nom, version, limites |
| GET | `/api/v2/files` | oui | fichiers reçus |
| POST | `/api/v2/transfers` | oui | créer un transfert |
| GET | `/api/v2/transfers/{id}` | oui | état / offset reçu |
| PUT | `/api/v2/transfers/{id}/chunks` | oui | envoyer un morceau |
| POST | `/api/v2/transfers/{id}/complete` | oui | vérifier SHA-256 et finaliser |
| GET | `/api/v2/outbox` | oui | fichiers proposés par le PC |
| GET | `/api/v2/outbox/{id}` | oui | télécharger (Range supporté) |

### Créer un transfert

```http
POST /api/v2/transfers
Content-Type: application/json
X-FileBridge-Token: <token>

{"name":"photo.jpg","size":12345,"sha256":"<hex optionnel>"}
```

Réponse : `{"id":"<id>","offset":0,"size":12345}`

### Envoyer un morceau

```http
PUT /api/v2/transfers/{id}/chunks
Content-Type: application/octet-stream
X-FileBridge-Token: <token>
X-Chunk-Offset: 1048576

<octets>
```

Réponse : `{"received":2097152}`

- Le premier morceau commence à l'offset `0`.
- En cas de coupure, Android relit `GET /api/v2/transfers/{id}` et reprend à
  `received`.
- Un offset incorrect renvoie `409` avec l'offset attendu.

### Finaliser

```http
POST /api/v2/transfers/{id}/complete
Content-Type: application/json
X-FileBridge-Token: <token>

{"sha256":"<hex>"}
```

Le PC vérifie le SHA-256 avant de renommer le fichier. Un fichier corrompu est
supprimé et la requête renvoie `400`.

### Boîte d'envoi PC → téléphone

Les fichiers ajoutés dans l'interface Windows sont exposés par
`GET /api/v2/outbox`. Android les télécharge via `GET /api/v2/outbox/{id}` et les
enregistre dans le dossier privé de l'application
(`Android/data/com.filebridge.android/files/FileBridge`).

### Compatibilité v1

`GET /api/files`, `POST /api/files` et `GET /api/files/{id}` restent disponibles
pour les anciens clients.
