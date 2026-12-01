# FileBridge — expérience et sécurité

## Expérience utilisateur

L’interface privilégie une action principale unique : **Nouveau transfert**. La fenêtre affiche toujours l’état de la session : préparation, attente du téléphone, transfert, terminé ou erreur.

Les fichiers sont regroupés par catégories comme dans un explorateur : Images, Vidéos, Documents, Audio, Archives et Autres. Chaque catégorie affiche une icône, le nombre d’éléments et la taille totale.

Chaque transfert affiche une progression déterminée lorsque la taille est connue, le débit, le temps restant estimé et un bouton Annuler. Les opérations réseau utilisent un état de chargement et des messages d’erreur compréhensibles.

## Sécurité

- session temporaire avec expiration de 10 minutes ;
- token aléatoire à usage limité ;
- confirmation explicite de la session côté Windows ;
- nom de fichier nettoyé avec `Path.GetFileName` ;
- fichiers temporaires écrits dans un fichier `.part`, puis renommés après succès ;
- limites de taille et de nombre configurables ;
- pas d’accès aux répertoires en dehors de `Documents/FileBridge/Transfers` ;
- le serveur ne répond qu’aux routes prévues et rejette les méthodes inconnues ;
- HTTPS local recommandé pour la version production avec certificat épinglé dans l’application Android.

## Réseau direct

Le protocole prévoit un mode `direct-hotspot` et un mode `same-wifi`. La création automatisée d’un hotspot est dépendante des permissions du système : Android ne permet pas toujours à une application classique d’activer le hotspot sans intervention système. L’application doit donc proposer l’activation guidée du point d’accès et revenir proprement au Wi‑Fi local si nécessaire, sans prétendre qu’un hotspot a été créé.
