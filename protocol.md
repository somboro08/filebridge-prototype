# FileBridge local protocol

Base URL: `http://<ip-du-pc>:47821`

## Pairing

The Windows app generates a random 32-byte token. The Android app sends it as:

```http
X-FileBridge-Token: <token>
```

## List files

```http
GET /api/files
X-FileBridge-Token: <token>
```

Response:

```json
{"files":[{"id":"...","name":"photo.jpg","size":12345,"createdAt":"2026-11-30T23:00:00Z"}]}
```

## Upload

```http
POST /api/files
Content-Type: application/octet-stream
X-FileBridge-Token: <token>
X-File-Name: photo.jpg
```

## Download

```http
GET /api/files/{id}
X-FileBridge-Token: <token>
```
