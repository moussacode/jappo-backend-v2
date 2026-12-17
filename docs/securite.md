# Audit de sécurité JAPPO (avant l'étape 53)

Date : 17/12/2026. Branche `refonte/52-paiement` (back et front).
Le but est de savoir si l'application résiste à une personne qui veut entrer chez une autre structure,
voler une session, injecter du code ou fausser un paiement. Les emails et le vrai prestataire de
paiement ne sont pas encore branchés : ils feront l'objet d'un contrôle à part.

## Échelle de gravité

| Niveau | Signification |
|---|---|
| **Critique** | Faille exploitable aujourd'hui : fuite de données ou prise de contrôle. |
| **Élevée** | Exploitable sous certaines conditions, ou dès la mise en ligne. |
| **Moyenne** | Affaiblit une défense, ou dégrade le service face à un attaquant. |
| **Faible** | Bonne pratique manquante, sans risque direct. |

## En bref

- **Aucune faille critique ni élevée** n'a été trouvée dans le code actuel.
- Une seule faille réelle a été trouvée pendant l'étape 52 : une réservation était visible par un compte
  qui n'avait pas encore confirmé son adresse. Elle est corrigée et un test la couvre (§ 3).
- Le scan ZAP a trouvé des **erreurs 500** sur des requêtes mal formées. Ce n'est pas une faille, mais elles
  remplissent les journaux et laissent croire à une faille exploitable. Elles sont corrigées, et des tests les
  couvrent (§ 4).
- Cinq points sont **à régler avant la mise en ligne**. Ils dépendent du serveur de production, pas du code
  (§ 6).

## 1. Outils et méthode

| Contrôle | Outil | Résultat |
|---|---|---|
| Analyse du code (OWASP Top 10, Java, TypeScript, secrets) | Semgrep, 176 règles sur 893 fichiers | **0 alerte** |
| Attaque de l'API en marche, connecté comme admin | OWASP ZAP 2.17.1, scan actif sur 206 routes | 0 alerte haute ; erreurs 500 corrigées (§ 4) |
| Tour de toutes les routes, sans les nommer une à une | Tests automatiques (`src/test/java/sn/jappo/security/`) | 7 tests, tous verts |
| Dépendances du front | `npm audit --omit=dev` | 2 alertes, corrigées : **0 restante** |
| Jeton de connexion trafiqué | Requêtes à la main | Tous refusés (401) |
| Relecture ciblée | Lecture du code : SQL, fichiers, paiement, redirections, stockage | Voir § 2 et § 5 |

Les tests de routes tournent à chaque `mvn test` : une route ajoutée demain est contrôlée d'office.

## 2. Ce qui tient

**Entrer sans être connecté.** Plus de 150 routes privées ont été appelées sans jeton : toutes répondent 401
(`RouteSweepSecurityTest`). Les seules routes ouvertes sont celles prévues : pages publiques, connexion,
inscription, liens d'invitation et de réunion, contact, formules.

**Entrer chez une autre structure.** Un admin de la structure A a appelé chacune des plus de 80 routes de la
structure B : aucune ne répond, ni par une réussite ni par une erreur 500.

**Dépasser son rôle dans sa structure.** Pour chaque route de structure, le test lit l'action déclarée
(`@Authorize`) et appelle la route avec un coach puis avec un participant qui n'y ont pas droit. Toutes
répondent 403 (`RoleMatrixSecurityTest`). La console de l'équipe JAPPO répond 403 à un compte ordinaire.

**Jeton de connexion.** Jeton sans signature (`alg: none`), signature retirée, signature d'une autre clé,
identité changée, version de session changée : tout est refusé. La déconnexion de tous les appareils invalide
bien les anciens jetons (ZAP l'a démontré malgré lui au premier passage). Le jeton d'accès n'est gardé
qu'en mémoire. Le jeton de renouvellement est dans un cookie `httpOnly`, `SameSite=Strict`, que le JavaScript
ne peut pas lire.

**Injection SQL.** Toutes les valeurs venant de l'utilisateur passent en paramètres. Les rares morceaux de
requête assemblés sont des constantes. Les recherches échappent `%` et `_`. ZAP n'a trouvé aucune injection.

**Injection de code dans les pages (XSS).** Angular échappe tout ce qu'il affiche. Le seul HTML inséré tel
quel est la réponse de l'assistant, qui passe par le filtre d'Angular. Les icônes sont des dessins fixes.
Les liens saisis (site du projet, ressource, livrable) n'acceptent que `http` et `https`. L'API répond avec
une politique de contenu `default-src 'none'`. Les emails partent en texte brut : pas de HTML à injecter.
ZAP signale une « faiblesse XSS » sur les titres de programme : le texte `<script>` est bien stocké tel
quel, mais l'API renvoie du JSON et l'écran l'affiche comme du texte. C'est un faux positif.

**Fichiers envoyés.** Le type est vérifié sur le contenu réel (Tika), pas sur le nom. Une liste blanche
exclut le HTML et le SVG. Les téléchargements partent en pièce jointe : un fichier piégé ne s'exécute
pas dans le navigateur.

**Paiement.** Le montant vient toujours de la réservation en base, jamais du navigateur. Une clé
d'idempotence empêche de payer deux fois. L'issue d'un paiement n'est prise en compte qu'une fois. Aucune
route publique ne permet de déclarer un paiement réussi. Une réservation n'appartient qu'à son compte, ou
à son adresse une fois celle-ci confirmée.

**Force brute.** Connexion (5 par minute par IP et par adresse), mot de passe oublié, inscription,
paiement, réservation, assistant, support : tout est limité.

**Redirections.** L'adresse de retour après connexion est filtrée (`safeReturnUrl`) : impossible
d'envoyer quelqu'un vers un site extérieur.

**Appels sortants (SSRF).** Le serveur ne va jamais chercher une adresse donnée par l'utilisateur. Les liens
sont seulement vérifiés, puis enregistrés.

**Erreurs.** Aucune trace technique n'est renvoyée (`server.error.include-message=never`) ; une erreur
inattendue répond par un code et un numéro de suivi.

## 3. Faille trouvée et corrigée pendant l'étape 52

| Gravité | Problème | Correction | Test |
|---|---|---|---|
| **Élevée** | Un compte créé avec l'adresse de quelqu'un d'autre, pas encore confirmée, voyait les réservations faites à cette adresse et pouvait les annuler ou les payer. | Une réservation appartient au compte qui l'a faite, ou à son adresse **seulement une fois confirmée** (`CoachReads.MINE`). Corriger son adresse ne déplace plus les réservations d'un autre. | `BookingPaymentFlowTest.compte_non_verifie_se_connecte_mais_ne_voit_pas_les_reservations_d_une_autre_adresse` |

## 4. Corrigé pendant cet audit

| Gravité | Problème | Correction | Test |
|---|---|---|---|
| **Moyenne** | Des requêtes mal formées faisaient répondre **500** : paramètre trop long (`?invite=` de 300 caractères), envoi de fichier coupé en route, type de contenu inattendu. Le scan en a produit plus de 250. Un attaquant peut ainsi remplir les journaux et noyer une vraie alerte. | Le gestionnaire d'erreurs répond 422 (paramètre invalide), 400 (requête mal formée, fichier tronqué, en-tête manquant), 415 (type de contenu) ou 406. | `MalformedRequestSecurityTest` (3 tests) |
| **Moyenne** | Le routeur Angular 21.2.21 avait 3 failles de déni de service, actives seulement avec le rendu côté serveur, que JAPPO n'utilise pas. `websocket-driver` avait une faille critique, côté serveur Node. | Angular passé en 21.2.27 (build et CLI 21.2.33), `npm audit fix`. | `npm audit --omit=dev` : 0. Build et 46 tests front verts. |

## 5. Points faibles restants, sans danger aujourd'hui

| Gravité | Point | Recommandation |
|---|---|---|
| Faible | La description de l'API (`/api/v1/openapi.json`) est publique. Elle ne contient aucun secret, mais elle donne la carte des routes. L'interface Swagger est déjà coupée par défaut. | La couper en production (`springdoc.api-docs.enabled=false`). |
| Faible | Les compteurs anti-force-brute sont en mémoire : un redémarrage les remet à zéro, et deux serveurs ne les partagent pas. | Suffisant avec un seul serveur. Passer à Redis le jour où il y en aura plusieurs. |
| Faible | 27 alertes `npm audit` restent dans les outils de développement (puppeteer, zod…). Ces outils ne sont jamais livrés aux utilisateurs. | Les mettre à jour à l'occasion. |

## 6. À régler avant la mise en ligne

Ces points ne sont pas des failles du code. Ils dépendent du serveur de production.

| Gravité | Point | Pourquoi | À faire |
|---|---|---|---|
| **Élevée** | **Adresse IP derrière un proxy.** Le serveur lit l'IP de la connexion. Derrière Nginx ou un hébergeur, toutes les personnes auront la même IP : la limite « 5 connexions par minute » deviendrait commune à tout le monde, et un seul attaquant bloquerait la connexion de tous. | Les limites par IP perdent leur sens. | Régler `server.forward-headers-strategy=native` et n'accepter `X-Forwarded-For` que du proxy de confiance. |
| **Élevée** | **Prestataire de paiement factice.** Il est toujours actif : en production, tout paiement réussirait sans argent. | Places et reçus gratuits. | Le réserver au profil `dev` quand le vrai prestataire arrivera (étapes 53 à 55). La route de retour du prestataire devra **vérifier sa signature**. |
| Moyenne | **HTTPS et en-têtes.** En local tout est en HTTP. | Le cookie de session doit voyager chiffré. | HTTPS partout et `Strict-Transport-Security`. Le cookie est déjà `Secure` par défaut (`APP_COOKIE_SECURE`) : ne pas le désactiver en production. |
| Moyenne | **Secrets.** La clé des jetons, le mot de passe de la base et celui du super-admin viennent de `.env`. | Une clé de démo en production permettrait de fabriquer des jetons. | Nouvelles valeurs longues et aléatoires en production, jamais dans Git. |
| Faible | **Description de l'API et Swagger** (voir § 5). | | Les couper en production. |

## 7. Pas encore contrôlé

- Les **emails réels** (SPF, DKIM, DMARC, liens dans les messages) : quand le prestataire sera branché.
- Le **vrai paiement** (signature des retours, remboursements) : étapes 53 à 55.
- Le **temps réel** (WebSocket) et la **visio** : déjà couverts par `WebSocketSecurityTest`, pas re-scannés par ZAP.
- Un **test d'intrusion par une personne extérieure** avant l'ouverture au public reste conseillé.
