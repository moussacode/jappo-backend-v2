# JAPPO : architecture de l'API v1 (étape 4)

Statut : validé (20/11/2026), avec les décisions du § 13.
Sources : `docs/produit.md` (rôles, parcours, droits) et `docs/modele-donnees.md` (schéma).

---

## 1. Conventions

| Sujet | Règle |
|---|---|
| Base | `/api/v1`. Le numéro de version ne change que pour une rupture de contrat. |
| Structure active | **Dans le chemin** : `/api/v1/orgs/{orgId}/…`. Plus d'en-tête `X-Structure-Id`. Le chemin est explicite, visible dans les journaux, utilisable dans un lien (export CSV, fichier) ; un même utilisateur peut avoir deux onglets sur deux structures. |
| Ressources | Noms au pluriel, en anglais, en `kebab-case` : `/programs`, `/cohort-activities`. |
| Actions | Une transition d'état est un `POST` sur un sous-chemin verbal : `/approve`, `/promote`, `/close`. Jamais un `PATCH` du champ `status`. |
| JSON | `camelCase`. Les propriétés inconnues sont **refusées** (400), pour qu'une faute de frappe ne passe pas en silence. |
| Identifiants | UUID en texte (`"0193f6c2-…"`). |
| Langue | L'écran envoie toujours `Accept-Language` (`fr` ou `en`) : langue des messages renvoyés, et d'un compte ou d'une structure créés par la requête. Les codes (`status`, `code` d'erreur…) ne changent jamais avec la langue. |
| Dates | Instants en ISO 8601 UTC (`2026-11-20T10:00:00Z`) ; dates sans heure en `YYYY-MM-DD`, dans le fuseau de la structure. |
| Valeurs calculées | Renvoyées dans les réponses (`status`, `progress`, `currentStep`…), jamais acceptées en entrée. |
| Méthodes | `GET` lit ; `POST` crée ou déclenche une action ; `PATCH` modifie partiellement ; `PUT` remplace un ensemble (liste de coachs, brouillon) ; `DELETE` retire. |
| Verrou optimiste | Les objets édités à plusieurs (programme, cohorte, livrable) renvoient `version` ; un `PATCH` doit la renvoyer. Si elle a changé entre-temps : 409 `VERSION_CONFLICT`. |

---

## 2. Authentification et sessions

- **Jeton d'accès** : JWT signé, durée **15 minutes**, dans l'en-tête `Authorization: Bearer …`.
  Le front-end le garde **en mémoire seulement** (pas de `localStorage`). Contenu : identifiant
  du compte et `tokenVersion`, rien d'autre (les rôles dépendent de la structure, vérifiés à
  chaque requête).
- **Jeton de renouvellement** : cookie `httpOnly`, `Secure`, `SameSite=Strict`, limité au chemin
  `/api/v1/auth`, durée 14 jours. **Rotation** à chaque usage ; réutilisation d'un jeton déjà
  remplacé : toute la famille est révoquée et la personne doit se reconnecter.
- **Révocation** : « Se déconnecter » révoque la famille du jeton ; « Se déconnecter partout » et
  le changement de mot de passe incrémentent `tokenVersion`, ce qui invalide tous les jetons
  d'accès en moins de 15 minutes et tous les jetons de renouvellement immédiatement.
- **Protection CSRF** : seul `/auth/refresh` lit un cookie. Il exige `SameSite=Strict`, un
  en-tête `Origin` égal à l'URL du front-end et l'en-tête `X-Requested-With: jappo`.
- **Mots de passe** : 10 caractères minimum, refus des mots de passe trop courants (liste
  embarquée), BCrypt. Pas d'autres règles de composition.
- **Connexion Google** : jeton Google vérifié côté serveur, rattaché à `google_subject`.

---

## 3. Droits

### 3.1 Notation utilisée dans les tableaux

| Code | Qui |
|---|---|
| **P** | Public, sans connexion |
| **U** | Toute personne connectée |
| **A** | Admin de la structure |
| **C** | Coach de la structure (toutes ses cohortes) |
| **C·c** | Coach **de la cohorte concernée** |
| **C·é** | Coach **éditeur du programme concerné** |
| **E·p** | Entrepreneur **porteur du projet concerné** |
| **E·c** | Entrepreneur ayant une participation dans la **cohorte concernée** |
| **M** | Tout membre actif de la structure |
| **SA** | Super-admin de la plateforme |
| **SP** | Support de la plateforme (étape 39) |

L'admin peut tout ce que peut un coach : partout où figure **C·c**, l'admin est aussi autorisé.

### 3.2 Comment c'est appliqué

1. **Authentification** : filtre JWT (jeton valide, `tokenVersion` à jour, compte non désactivé).
2. **Adhésion** : pour toute route `/orgs/{orgId}/…`, un filtre vérifie que le compte a un membre
   **actif** dans cette structure, puis fixe la structure active pour Hibernate (`@TenantId`).
   Sinon : **404** (on ne révèle pas l'existence d'une structure).
3. **Rôle et périmètre** : **une seule syntaxe**, une annotation par route,
   `@Authorize(Action.X)`. Elle délègue à une **politique d'accès par module**
   (`ProgramPolicy`, `CohortPolicy`, `DeliverablePolicy`…) qui sait répondre aux questions
   « est-il coach de cette cohorte ? », « est-il porteur de ce projet ? ». Plus aucun
   `hasRole` / `hasAuthority` mélangés, plus aucune vérification écrite dans un contrôleur.
4. **Objet d'une autre structure** ou **non visible** pour ce rôle : **404**, jamais 403. Le 403
   est réservé au cas où la personne voit l'objet mais n'a pas le droit d'agir dessus (un coach
   qui tente de promouvoir, par exemple).
5. **Test** : les tableaux de droits du § 8 sont recopiés dans un test de matrice qui appelle
   chaque route avec chaque rôle et vérifie le code attendu.

---

## 4. Format des réponses

### 4.1 Objet seul

L'objet est renvoyé directement, sans enveloppe.

```json
{
  "id": "0193f6c2-7a10-7c4e-9b1a-2f0c5d3e8a11",
  "name": "AgriFresh",
  "sector": "Agriculture",
  "holders": [{ "memberId": "…", "firstName": "Fatou", "lastName": "Ndiaye" }],
  "currentEnrollment": {
    "id": "…", "cohortId": "…", "cohortName": "Cohorte 2026-B", "programName": "Pré-incubation",
    "status": "IN_PROGRESS", "progress": 64, "currentStep": { "id": "…", "title": "Proposition de valeur" },
    "lateCount": 1, "pendingReviewCount": 0, "daysInStep": 12, "stalled": false
  },
  "createdAt": "2026-03-02T09:14:00Z"
}
```

### 4.2 Liste paginée

```json
{
  "items": [ … ],
  "page": { "number": 0, "size": 50, "totalElements": 213, "totalPages": 5 }
}
```

- Paramètres : `page` (à partir de 0), `size` (défaut 50, maximum 100), `sort` répétable
  (`sort=progress,desc&sort=name,asc`). Seuls les champs listés pour chaque route sont triables ;
  un autre champ donne 400.
- Filtres : paramètres nommés (`status=IN_PROGRESS&cohortId=…&late=true&q=agri`).
- Les petites listes bornées par nature (étapes d'un programme, coachs d'une cohorte) sont
  renvoyées sans pagination, sous `items`.

### 4.3 Codes de succès

| Code | Quand |
|---|---|
| 200 | Lecture, modification, action qui renvoie l'objet modifié |
| 201 | Création, avec l'en-tête `Location` et l'objet créé |
| 204 | Suppression, action sans contenu à renvoyer |

---

## 5. Erreurs : un seul format

Toutes les erreurs, y compris celles des filtres de sécurité, utilisent le format **Problem
Details** (RFC 9457), type `application/problem+json` :

```json
{
  "type": "about:blank",
  "title": "Certaines informations sont invalides.",
  "status": 422,
  "code": "VALIDATION_FAILED",
  "detail": "Corrigez les champs indiqués.",
  "errors": [
    { "field": "plannedEndDate", "code": "DATE_BEFORE_START", "message": "La date de fin doit suivre la date de début." }
  ],
  "traceId": "4bf92f3577b34da6"
}
```

- `type` : `APP_ERROR_BASE_URL` + le code en minuscules avec tirets (ex. `…/validation-failed`) si la
  variable est définie ; sinon `about:blank`, la valeur neutre prévue par la RFC 9457. Le front-end
  ne s'appuie jamais sur `type`, seulement sur `code`.
- `title` et `message` sont en français, prêts à afficher ; `code` est stable, pour le
  front-end ; `traceId` relie l'erreur aux journaux. Jamais de trace technique ni de message SQL.

| Statut | Code | Quand |
|---|---|---|
| 400 | `MALFORMED_REQUEST` | JSON invalide, propriété inconnue, paramètre de tri ou de filtre inconnu |
| 401 | `UNAUTHENTICATED` | Jeton absent, expiré ou révoqué |
| 403 | `FORBIDDEN` | L'objet est visible mais l'action n'est pas permise à ce rôle |
| 403 | `PLAN_LIMIT_REACHED` | Limite du plan atteinte (ex. cohortes non closes) |
| 404 | `NOT_FOUND` | Objet inexistant, d'une autre structure, ou non visible pour ce rôle |
| 409 | `VERSION_CONFLICT` | Quelqu'un a modifié l'objet entre-temps |
| 409 | `INVALID_TRANSITION` | Transition d'état impossible (ex. valider un livrable « à rendre ») |
| 409 | `HAS_HISTORY` | Suppression refusée : l'objet a un historique (§ 12 du modèle) ; la réponse indique l'alternative (archiver, détacher, rendre facultative) |
| 409 | `DUPLICATE` | Doublon (invitation en attente pour cet email, nom de cohorte déjà pris) |
| 413 | `FILE_TOO_LARGE` | Fichier de plus de 25 Mo |
| 415 | `UNSUPPORTED_FILE_TYPE` | Type de fichier hors de la liste autorisée (type détecté sur le contenu) |
| 422 | `VALIDATION_FAILED` | Données bien formées mais invalides, avec la liste `errors` |
| 429 | `RATE_LIMITED` | Trop de requêtes ; en-tête `Retry-After` |
| 429 | `AI_QUOTA_EXHAUSTED` | Quota mensuel de l'assistant atteint |
| 500 | `INTERNAL_ERROR` | Erreur inattendue (message générique, `traceId`) |

---

## 6. Sécurité transverse

| Sujet | Règle |
|---|---|
| Validation | Chaque corps de requête est un DTO validé (`@Valid` obligatoire, vérifié par un test d'architecture) ; longueurs maximales alignées sur le schéma ; texte riche nettoyé (OWASP Java HTML Sanitizer, liste blanche de balises). |
| Limitation de débit | Par IP et par compte (Bucket4j, en mémoire : une seule instance sur le VPS). Connexion : 5 par minute par IP et par email. Mot de passe oublié : 3 par heure par email. Inscription : 5 par heure par IP. Assistant IA : 20 messages par minute par compte. Téléversement : 30 par minute par compte. Global : 300 requêtes par minute par compte. |
| Fichiers | Liste blanche (PDF, images PNG/JPEG/WebP, documents Office et OpenDocument, CSV, ZIP) ; type **détecté sur le contenu** (Tika), pas sur l'extension ; 25 Mo maximum ; nom de stockage aléatoire ; servis avec `Content-Disposition: attachment` et `X-Content-Type-Options: nosniff`. Un fichier téléversé mais jamais joint (livrable, logo, message, ressource) est supprimé au bout de 7 jours, chaque nuit. |
| CORS | Une seule origine : `APP_FRONTEND_URL`. `credentials` autorisés (cookie de renouvellement). |
| En-têtes | `Strict-Transport-Security`, `X-Content-Type-Options`, `Referrer-Policy: same-origin`, `Content-Security-Policy` stricte côté front-end. |
| Journaux | Jamais de jeton, de mot de passe ni de contenu de livrable. Identifiant de trace sur chaque requête. Pas de SQL affiché en production. |
| Énumération | Mot de passe oublié et inscription répondent de la même façon que l'email existe ou non. |
| Paiement | Le retour PayDunya est vérifié (signature et appel de confirmation au fournisseur) avant de modifier l'abonnement ; idempotent sur la référence. |
| Idempotence | En-tête `Idempotency-Key` accepté sur les créations sensibles au double clic : rendu de livrable, invitations groupées, paiement, message de discussion et réponse dans un échange avec un coach (file d'envoi hors ligne). |

---

## 7. Temps réel (WebSocket)

- Point d'entrée `/ws` (STOMP). La connexion exige le jeton d'accès dans l'en-tête STOMP
  `Authorization` ; sinon elle est refusée.
- Abonnement autorisé à **une seule destination** : `/user/queue/events`, propre à l'utilisateur
  connecté. Tout autre abonnement est refusé.
- Chaque événement porte `orgId`, `type` et un objet minimal ; le front-end ne recharge que ce qui
  le concerne.

| Type | Destinataires |
|---|---|
| `notification.created` | Le membre notifié |
| `deliverable.submitted` | Coachs de la cohorte et admins |
| `deliverable.changes_requested`, `deliverable.approved`, `deliverable.reopened` | Porteurs du projet |
| `deliverable.comment_created` | Porteurs et coachs de la cohorte, sauf l'auteur |
| `meeting.scheduled`, `meeting.updated`, `meeting.cancelled` | Participants |
| `invitation.accepted` | La personne qui a invité |
| `activity.added` | Porteurs des projets en cours concernés (tous, ou le seul projet d'une activité ponctuelle) |

---

## 8. Routes par module

Sauf indication, les chemins commencent par `/api/v1/orgs/{orgId}`. Dans la colonne Droits,
« A, C·c » signifie : admin, ou coach de la cohorte concernée.

### 8.1 Authentification et compte (hors structure, préfixe `/api/v1`)

| Méthode | Chemin | Droits | Rôle |
|---|---|---|---|
| POST | `/auth/signup` | P | Créer son compte **et** sa structure (devient admin) |
| POST | `/auth/login` | P | Connexion email + mot de passe ; renvoie le jeton d'accès, pose le cookie |
| POST | `/auth/google` | P | Connexion Google ; `{idToken, create?}` : avec `create: true` (réservation), le compte est créé s'il n'existe pas |
| POST | `/auth/quick-signup` | P, 20 par heure et par IP | Créer son compte dans une réservation (étape 52) : `{firstName, lastName, email, password}` ; la session s'ouvre sans attendre la vérification de l'adresse (lien envoyé). 409 `ACCOUNT_EXISTS` : se connecter |
| POST | `/auth/refresh` | P (cookie) | Nouveau jeton d'accès, rotation du cookie |
| POST | `/auth/logout` | U | Révoque la famille du jeton de renouvellement |
| POST | `/auth/logout-everywhere` | U | Incrémente `tokenVersion` |
| POST | `/auth/password/forgot` | P | Envoie un lien de réinitialisation (réponse identique dans tous les cas) |
| POST | `/auth/password/reset` | P | Nouveau mot de passe avec le jeton reçu |
| POST | `/auth/email/verify` | P | Valide l'adresse avec le jeton reçu |
| POST | `/auth/email/resend` | U | Renvoie l'email de vérification |
| GET | `/invitations/{token}` | P | Informations de l'invitation (structure, rôle, cohorte) |
| POST | `/invitations/{token}/accept` | P ou U | Crée le compte si besoin, crée le membre, et pour un entrepreneur le projet et sa participation |
| GET | `/me` | U | Profil et liste des structures (rôle dans chacune) |
| PATCH | `/me` | U | Nom, prénom, langue (`locale` : `fr`, `en`, `wo` ou `zdj`) ; null : inchangé |
| PUT | `/me/email` | U | `{email}` : corrige une adresse **pas encore vérifiée** (faute de frappe à la réservation). Les réservations suivent, le lien de vérification et les confirmations des séances à venir repartent à la nouvelle adresse (nouveau lien d'annulation). 409 `EMAIL_VERIFIED` ou `EMAIL_TAKEN` |
| POST | `/me/password` | U | Changer de mot de passe (ancien requis) ; révoque les autres sessions |
| PUT | `/me/photo` | U | Photo de profil (multipart `file`) : PNG, JPEG ou WebP lu sur le contenu, 1 Mo au plus (le navigateur l'envoie recadrée au carré, 320 px). La même dans toutes ses structures. 422 `IMAGE`, 413 |
| DELETE | `/me/photo` | U | Retirer sa photo |
| GET | `/me/photo` | U | Sa photo ; 204 s'il n'y en a pas. `MeResponse.photoVersion` (date en ms) sert de version |
| GET, PUT | `/me/notification-preferences` | U | Préférences par type d'événement |
| GET | `/document-templates` | U | Modèles de documents (BMC, business plan, pitch deck) et leur définition |
| GET | `/plans` | P | Plans d'abonnement publics |
| POST | `/webhooks/paydunya` | P (signé) | Retour de paiement PayDunya |

### 8.2 Structure, membres, invitations

| Méthode | Chemin | Droits | Rôle |
|---|---|---|---|
| GET | `` (la structure) | M | Profil (dont `type`, `foundedYear`, `address`, `linkedinUrl`, `hasLogo`), fuseau, seuils d'alerte |
| PATCH | `` | A | Profil, fuseau, `stalledThresholdDays`, `reviewDelayDays` ; null : inchangé, chaîne vide : effacé, `foundedYear` 0 : effacé. `type` : `INCUBATOR`, `ACCELERATOR`, `TIERS_LIEU`, `NGO`, `UNIVERSITY`, `PUBLIC`, `OTHER`. `defaultLocale` (`fr`, `en`, `wo`, `zdj`) : langue des invitations |
| PUT | `/logo` | A | Remplacer le logo (image PNG, JPEG ou WebP déjà téléversée, 2 Mo au plus) |
| DELETE | `/logo` | A | Retirer le logo |
| GET | `/logo` | M | L'image du logo (`organizationHasLogo` dans `/me` dit s'il existe) |
| GET | `/alert-preview` | A | Effet des seuils : jours dans l'étape de chaque projet en cours, jours d'attente de chaque livrable rendu (cohortes en cours) |
| GET | `/members` | A ; C (coachs, et entrepreneurs de ses cohortes) | Liste paginée, filtres `role`, `q`, `cohortId` ; tri `name`, `joinedAt` |
| GET | `/members/{id}` | A ; C (même périmètre) | Membre, ses cohortes et projets |
| GET | `/members/{id}/photo` | Tout membre | Photo de profil de la personne ; 204 si elle n'en a pas, 404 hors de la structure |
| PATCH | `/members/{id}` | A | Changer le rôle (refusé si c'est le dernier admin) |
| DELETE | `/members/{id}` | A | Retirer (`removed_at`), ou supprimer s'il n'a aucun historique |
| GET | `/invitations` | A ; C·c | Invitations, filtres `status`, `cohortId` |
| POST | `/invitations` | A (tout rôle) ; C·c (entrepreneurs de ses cohortes) | Créer une ou plusieurs invitations (`items[]`) ; réponse ligne par ligne |
| POST | `/invitations/{id}/resend` | A ; auteur | Nouveau jeton, nouvelle date d'expiration |
| DELETE | `/invitations/{id}` | A ; auteur | Annuler (`revoked_at`) |

### 8.3 Programmes et contenu

| Méthode | Chemin | Droits | Rôle |
|---|---|---|---|
| GET | `/programs` | A, C | Programmes dans l'ordre de leur chaîne (barre latérale) ; `archived=true` pour les archivés |
| POST | `/programs` | A | Créer |
| GET | `/programs/{id}` | A, C | Détails, programme suivant, éditeurs, nombre de cohortes |
| PATCH | `/programs/{id}` | A | Titre, description, programme suivant (refus si boucle) |
| PUT | `/programs/{id}/editors` | A | Liste des coachs éditeurs |
| POST | `/programs/{id}/duplicate` | A | Copie du contenu, sans cohortes |
| POST | `/programs/{id}/archive`, `/unarchive` | A | Archiver, désarchiver |
| DELETE | `/programs/{id}` | A | Corbeille si aucune cohorte, sinon 409 `HAS_HISTORY` |
| POST | `/programs/{id}/restore` | A | Annuler la suppression |
| GET | `/programs/{id}/dashboard` | A, C (ses cohortes seulement) | **Tableau de bord** en une réponse : alertes, cohortes par statut, répartition par étape ; filtre `cohortId` |
| GET | `/programs/{id}/content` | A, C | Étapes et activités, dans l'ordre |
| POST | `/programs/{id}/steps` | A, C·é | Ajouter une étape (position facultative, sinon en fin) |
| PATCH | `/steps/{id}` | A, C·é | Titre, description |
| POST | `/steps/{id}/move` | A, C·é | `{ "position": 2 }` ; renvoie le nouvel ordre |
| POST | `/steps/{id}/duplicate` | A, C·é | Copie de l'étape et de ses activités, juste après |
| DELETE | `/steps/{id}` | A, C·é | Corbeille (avec ses activités) |
| POST | `/steps/{id}/restore` | A, C·é | Annuler |
| POST | `/steps/{id}/activities` | A, C·é | Ajouter une activité |
| PATCH | `/activities/{id}` | A, C·é | Titre, description, type, obligatoire, échéance relative, livrable attendu |
| POST | `/activities/{id}/move` | A, C·é | `{ "stepId": "…", "position": 0 }` : réordonner ou changer d'étape |
| POST | `/activities/{id}/duplicate` | A, C·é | Copie juste après |
| DELETE | `/activities/{id}` | A, C·é | Corbeille |
| POST | `/activities/{id}/restore` | A, C·é | Annuler |
| PUT | `/activities/{id}/resources` | A, C·é | Ressources jointes |

Précisions de l'étape 7 (implémentation) :
- Les `PATCH` d'un programme, d'une étape et d'une activité reçoivent **l'état complet** de leurs
  champs modifiables : un champ absent vaut « vide ». C'est ce qu'envoie l'enregistrement au fil
  de la saisie, et c'est la seule façon d'effacer un champ (échéance, livrable attendu). Le `PATCH`
  d'un programme exige `version`.
- `GET /programs/{id}` renvoie `canEditContent` (la personne peut-elle modifier le contenu) et
  les compteurs `stepCount`, `activityCount`, `deliverableCount`. `GET /programs` renvoie aussi
  les compteurs.
- `GET /programs/{id}/content` renvoie `{ programId, canEdit, items: [étapes avec leurs activités] }` ;
  les déplacements (`/move`) renvoient le même objet, réordonné.
- `GET /programs/{id}/dashboard` et `PUT /activities/{id}/resources` arrivent avec les cohortes et
  la bibliothèque de ressources.

### 8.4 Cohortes

| Méthode | Chemin | Droits | Rôle |
|---|---|---|---|
| GET | `/cohorts` | A ; C (les siennes) | Filtres `programId`, `status` (`UPCOMING`, `IN_PROGRESS`, `CLOSED`) |
| POST | `/programs/{id}/cohorts` | A | **Lancer** : nom, dates, coachs ; copie le contenu (403 `PLAN_LIMIT_REACHED` si la limite est atteinte) |
| GET | `/cohorts/{id}` | A, C·c | Cohorte, coachs, compteurs |
| PATCH | `/cohorts/{id}` | A | Nom, date de début (recalcule les échéances non ajustées), date de fin prévue |
| PUT | `/cohorts/{id}/facilitators` | A | Coachs de la cohorte |
| GET | `/cohorts/{id}/content` | A, C·c, E·c | Contenu de la cohorte avec échéances effectives ; pour un entrepreneur, sans les activités ponctuelles des autres projets |
| GET | `/cohorts/{id}/enrollments` | A, C·c | Projets de la cohorte, progression, étape en cours, retards |
| GET | `/cohorts/{id}/program-diff` | A, C·c | Différences avec le programme |
| POST | `/cohorts/{id}/apply-program-changes` | A ; C·c qui est aussi C·é | Appliquer toutes les différences |
| POST | `/cohorts/{id}/close` | A | Clore : une issue par participation en cours (`COMPLETED`, `ON_HOLD`, `DROPPED`, ou `PROMOTE` avec `targetCohortId`) |
| DELETE | `/cohorts/{id}` | A | Seulement sans historique, sinon 409 `HAS_HISTORY` |
| POST | `/cohort-steps/{id}/activities` | A, C·c | Ajouter une activité de cohorte (`origin: COHORT`) ou ponctuelle (`origin: ENROLLMENT` + `enrollmentId`) |
| PATCH | `/cohort-activities/{id}` | A, C·c | Échéance seulement (`dueDateOverride`, null : début + N jours), toutes origines |
| PUT | `/cohort-activities/{id}` | A, C·c | État complet (titre, description, type, obligatoire, échéance, format, modèle, ressources) ; origine PROGRAM : 409 `FROM_PROGRAM` |
| POST | `/cohort-activities/{id}/move` | A, C·c | Origines COHORT et ENROLLMENT seulement (sinon 409 `FROM_PROGRAM`) ; renvoie le contenu |
| DELETE | `/cohort-activities/{id}` | A, C·c | Origines COHORT et ENROLLMENT, sans historique (livrable commencé, case cochée) ; sinon 409 `HAS_HISTORY` |
| POST | `/cohort-activities/{id}/restore` | A, C·c | Annuler la suppression |

### 8.5 Projets et participations

| Méthode | Chemin | Droits | Rôle |
|---|---|---|---|
| GET | `/projects` | A ; C (projets de ses cohortes) | **Écran Projets**. Filtres `programId`, `cohortId`, `status` répétable (`IN_PROGRESS`, `COMPLETED` — inclut les promus —, `PROMOTED`, `ON_HOLD`, `DROPPED`), `late`, `stalled`, `q` (nom du projet ou d'un porteur, sans accents ni casse) ; tri `name`, `program`, `cohort`, `progress`, `currentStep`, `status`, `lateCount`, `pendingReviewCount`, `daysInStep`, `lastActivityAt` (défaut : en cours d'abord, puis par nom). Chaque projet avec sa participation la plus récente parmi les cohortes retenues. En plus de `items` et `page` : `counts` (`all`, `inProgress`, `late`, `stalled`, `finished`, `stopped`), calculés avant les filtres de statut |
| GET | `/projects/export.csv` | A ; C (même périmètre) | Mêmes filtres et tri, toutes les lignes ; `columns` répétable = colonnes affichées (`name`, `holders`, `program`, `cohort`, `currentStep`, `progress`, `status`, `lateCount`, `pendingReviewCount`, `daysInStep`, `lastActivityAt`, `coaches` ; défaut : celles de l'écran). CSV UTF-8 avec BOM, séparateur `;` (Excel en français) ; une valeur qui commence par `= + - @` est préfixée d'une apostrophe (pas de formule exécutée) |
| GET | `/projects/{id}` | A, C·c, E·p | Projet, porteurs, **chemin**, participations |
| PATCH | `/projects/{id}` | A, E·p | Fiche : nom, accroche, description, secteur, ville, site ; `version` obligatoire (409 si un autre porteur a modifié entre-temps) |
| PUT, DELETE | `/projects/{id}/logo` | A, E·p | Logo : image PNG, JPEG ou WebP déjà téléversée, 2 Mo au plus |
| GET | `/projects/{id}/logo` | A, C·c, E·p | Image du logo (affichée telle quelle, `nosniff`, `sandbox`) |
| GET | `/projects/{id}/team` | A, C·c, E·p | Porteurs ; pour les porteurs et l'admin, invitations en attente |
| POST | `/projects/{id}/holder-invitations` | A, E·p | Inviter un co-porteur par email (un entrepreneur déjà membre accepte une fois connecté ; un admin ou un coach ne peut pas être porteur) |
| DELETE | `/projects/{id}/holder-invitations/{invitationId}` | A, E·p | Annuler l'invitation d'un co-porteur |
| DELETE | `/projects/{id}/holders/{memberId}` | A, E·p | Retirer un porteur, ou quitter le projet ; le dernier reste (409 `LAST_HOLDER`) |
| POST | `/projects/{id}/enrollments` | A | Réintégrer dans une cohorte (projet sans participation en cours) |
| GET | `/enrollments/{id}` | A, C·c, E·p | Participation : progression par étape, état de chaque activité, échéances |
| POST | `/enrollments/{id}/end` | A | Mettre fin : `COMPLETED`, `ON_HOLD` ou `DROPPED`, motif facultatif |
| POST | `/enrollments/{id}/promote` | A | Vers une cohorte à venir ou en cours du programme suivant ; motif obligatoire si des activités obligatoires ne sont pas terminées |
| PUT | `/enrollments/{id}/completions/{cohortActivityId}` | A, C·c, E·p | Marquer faite une activité sans livrable |
| DELETE | `/enrollments/{id}/completions/{cohortActivityId}` | A, C·c, E·p | Marquer non faite |
| GET | `/my-journey` | E | **Mon parcours** : ses projets, chemin, progression, « à faire maintenant », étapes et activités, prochaine séance |
| GET | `/home` | A, C (ses cohortes seulement) | **Accueil** : dans tous ses programmes, alertes (livrables à relire en tête, puis retards et blocages, des plus anciens aux plus récents), cohortes en cours et à venir, séances et ateliers des 14 prochains jours, nombre de projets en cours et terminés. Les premiers pas se calculent côté écran |
| GET | `/search?q=` | A ; C | **Recherche ⌘K** (étape 14), sans accents ni casse, limitée à ce que la personne voit : `programs` (archivés après les actifs), `cohorts` (le coach : les siennes ; closes après), `projects` (nom ou porteur, même périmètre que l'écran Projets), `members` (admin seulement), `activities` (programmes actifs, avec étape et programme). `limit` résultats par groupe (5 par défaut, 1 à 20, sinon 422 `LIMIT_RANGE`), les plus proches d'abord : le nom commence par la recherche, puis un de ses mots, puis il la contient. `q` vide : groupes vides ; plus de 100 caractères : 422 `QUERY_TOO_LONG`. L'entrepreneur n'appelle pas cette route : sa palette cherche dans Mon parcours, déjà chargé |

### 8.6 Livrables

Un livrable est désigné par sa participation et son activité :
`/enrollments/{enrollmentId}/deliverables/{cohortActivityId}`. Cette adresse existe avant même le
premier enregistrement (statut `TO_SUBMIT`) : il n'y a qu'une seule façon de désigner un
livrable, qu'il ait déjà été commencé ou non.

`GET /enrollments/{eid}/feedback` (porteurs, coachs de la cohorte, admin ; étape 29) : les 6 derniers
retours de l'équipe sur les livrables du projet (`activityId`, `activityTitle`, `kind` parmi
`CHANGES_REQUESTED`, `APPROVED`, `REOPENED`, `COMMENT`, `body`, `author`, `at`), du plus récent au plus
ancien ; les messages des porteurs n'y figurent pas. Pour l'accueil de l'entrepreneur.

| Méthode | Chemin (`…/enrollments/{eid}/deliverables`) | Droits | Rôle |
|---|---|---|---|
| GET | `` | A, C·c, E·p | Tous les livrables attendus de la participation, avec statut et échéance |
| GET | `/{caid}` | A, C·c, E·p | Statut, échéance effective, versions (sans contenu), droits de l'utilisateur sur ce livrable |
| GET | `/{caid}/draft` | E·p | Brouillon (texte ou document) |
| PUT | `/{caid}/draft` | E·p | Enregistrer le brouillon (bouton « Enregistrer le brouillon » ou Ctrl/⌘ + S : rien ne part tout seul) |
| DELETE | `/{caid}/draft` | E·p | Abandonner le brouillon |
| POST | `/{caid}/submissions` | E·p | **Rendre** : à partir du brouillon, ou avec `fileId` / `url` ; crée la version suivante ; 409 si le statut ne le permet pas. En-tête `Idempotency-Key` facultatif (64 car.) : la même clé renvoyée rend le livrable tel quel, sans seconde version |
| GET | `/{caid}/versions/{number}` | A, C·c, E·p | Contenu d'une version |
| GET | `/{caid}/versions/{number}/file` | A, C·c, E·p | Fichier de la version |
| GET | `/{caid}/comments` | A, C·c, E·p | Fil, dans l'ordre |
| POST | `/{caid}/comments` | A, C·c, E·p | Commenter (avec `versionNumber` facultatif) |
| PATCH | `/{caid}/comments/{commentId}` | auteur, 15 minutes | Modifier son commentaire |
| DELETE | `/{caid}/comments/{commentId}` | auteur, 15 minutes | Supprimer son commentaire (« message supprimé ») |
| POST | `/{caid}/request-changes` | A, C·c | Texte obligatoire, `correctionDueDate` facultative |
| POST | `/{caid}/approve` | A, C·c | Valider (texte facultatif) |
| POST | `/{caid}/reopen` | A, C·c | Rouvrir un livrable validé (texte obligatoire) |

L'écran **Document** utilise ces mêmes routes : la définition du modèle vient de
`/document-templates`, le contenu du brouillon ou de la version.

Précisions (étape 9) :

- `GET /cohorts/{id}/reviews` (A, C·c) : la file « À relire » de la cohorte, livrables rendus
  qui attendent un retour, du plus ancien au plus récent.
- La réponse d'un livrable porte ses droits (`canSubmit`, `canEditDraft`, `canReview`,
  `canReopen`, `canComment`), l'échéance effective (`correctionDue` quand c'est l'échéance de
  correction) et `late`. Le brouillon n'est renvoyé qu'aux porteurs.
- Rendre un texte ou un document sans contenu dans la requête reprend le brouillon. Le brouillon
  disparaît au rendu. Un fichier se joint par `fileId` : il doit avoir été téléversé par la
  personne qui rend.
- Les cohortes et participations renvoient `toReviewCount` ; Mon parcours renvoie, par activité,
  `deliverableStatus` et `versionCount`. Le tableau de bord ajoute l'alerte `REVIEW` (retour en
  attente) avec `activityId` ; chaque alerte porte `overdue` (pour `REVIEW` : attente au-delà du
  délai de retour de la structure ; toujours vrai pour `LATE` et `STALLED`).
- Notifications (étape 10) : voir § 8.10.

### 8.7 Ressources et fichiers

| Méthode | Chemin | Droits | Rôle |
|---|---|---|---|
| POST | `/files` | M | Téléverser (multipart) ; renvoie `id`, nom, type détecté, taille. Le fichier reste privé à son auteur tant qu'il n'est rattaché à rien ; purgé s'il reste orphelin |
| GET | `/resources` | A, C | Bibliothèque, filtres `q` (titre et description), `kind` (`FILE`, `LINK`), `archived` ; tri `title`, `createdAt` (défaut : les plus récentes) ; `usage` : nombre d'activités (programmes et cohortes) où la ressource sert |
| POST | `/resources` | A, C | Créer : `fileId` (fichier téléversé par la personne) **ou** `url` (http ou https ; « exemple.sn » devient « https://exemple.sn » ; sinon 422 `INVALID_URL`). Sans titre : le nom du fichier sans extension, ou le site du lien |
| GET | `/resources/{id}` | A, C | Une ressource |
| PATCH | `/resources/{id}` | A, C | Titre, description ; pour un lien, son adresse |
| POST | `/resources/{id}/archive`, `/unarchive` | A, C | Archiver, désarchiver |
| DELETE | `/resources/{id}` | A, C | Seulement si jamais jointe, sinon 409 `HAS_HISTORY` |
| GET | `/resources/{id}/file` | A, C ; E (si jointe à une activité de la cohorte d'un de ses projets, commune ou propre au projet ; sinon 404) | Télécharger (pièce jointe, `nosniff`, jamais en cache) |
| GET | `/my-resources` | M | **Page Ressources** (étape 18) : `received` (ressources jointes aux activités de ses projets, participation la plus récente, avec étape et activité), `personal` (les siennes, et celles que des co-porteurs partagent avec ses projets), `projects` |
| POST | `/my-resources` | M | Ajouter à soi un lien ou un fichier téléversé ; `projectId` : partager avec les porteurs d'un projet que l'on porte (sinon 422 `NOT_A_HOLDER`) |
| PATCH, DELETE | `/my-resources/{id}` | auteur | Modifier (état complet, `projectId` nul : privée) ou supprimer |
| GET | `/logo` | M | Logo de la structure |

Une ressource personnelle (`owner_member_id`) n'est jamais dans la bibliothèque de l'équipe ni jointe à une activité ; son fichier se télécharge par son auteur, ou par les porteurs du projet avec lequel il la partage.

Joindre (étape 16) : `resourceIds` dans POST et PATCH d'une activité du programme (absent : inchangées) ; les
activités renvoient `resources` (titre, type, lien ou nom de fichier, taille, archivée). Au lancement, la
cohorte reçoit une copie ; `PUT /cohort-activities/{id}/resources` (A, C·c) l'ajuste ensuite sans toucher au
programme. Une ressource archivée reste jointe là où elle l'était, mais ne se joint plus ailleurs (422
`RESOURCE_ARCHIVED`). La recherche ⌘K renvoie aussi `resources` (hors archivées).

Un fichier ne se télécharge que **par l'objet qui le contient** (version de livrable, ressource,
logo), avec les droits de cet objet. Il n'y a pas de route générique de téléchargement.

### 8.8 Séances

| Méthode | Chemin | Droits | Rôle |
|---|---|---|---|
| GET | `/meetings` | A (toutes) ; C (les siennes, et toutes celles d'une de ses cohortes avec `cohortId` ou `enrollmentId`) ; E (les siennes) | Séances pas terminées avant `from` (défaut : maintenant) et commençant avant `to` (défaut : un an plus tard, 18 mois au plus), par date. Filtres `cohortId`, `enrollmentId` |
| GET | `/meetings/candidates` | A, C·c | Personnes à inviter : l'équipe (admins, coachs) et les porteurs des projets en cours de la cohorte (`cohortId`) ou du projet (`enrollmentId`), avec le nom de leur projet |
| POST | `/meetings` | A, C·c | Planifier : `plan` (`title`, `description`, `startsAt`, `durationMinutes` 5 à 480, `mode` `ONLINE` ou `IN_PERSON`, `location` obligatoire en présentiel), rattachement facultatif (`cohortId`, `enrollmentId`, `cohortActivityId` d'une séance ou d'un atelier), `participantIds` (100 au plus ; un coach n'invite que l'équipe et les entrepreneurs de la cohorte : 422 `PARTICIPANT_OUT_OF_SCOPE`). L'animateur est la personne qui planifie. Participants prévenus (`meeting.scheduled`) |
| GET | `/meetings/{id}` | A, animateur, participants, C·c | Détails : statut calculé (`UPCOMING`, `LIVE`, `ENDED`, `CANCELLED`), contexte (cohorte, programme, projet, activité), participants et présence, compte rendu, `canManage`, `canJoin`, `joinOpensAt` |
| PATCH | `/meetings/{id}` | A, animateur | Modifier titre, description, horaire, durée, mode, lieu ; participants prévenus d'un changement d'horaire ou de lieu (`meeting.updated`). Séance annulée : 409 `MEETING_CANCELLED` |
| PUT | `/meetings/{id}/participants` | A, animateur | Remplacer les participants (présence gardée pour ceux qui restent) ; les nouveaux sont prévenus si la séance est à venir |
| PUT | `/meetings/{id}/attendance/{memberId}` | A, animateur | Présence `{present}` ; seulement une fois la séance commencée (409 `MEETING_NOT_STARTED`) |
| PUT | `/meetings/{id}/summary` | A, animateur | Compte rendu, visible des participants ; vide : supprimé |
| POST | `/meetings/{id}/cancel` | A, animateur | Annuler ; participants prévenus (`meeting.cancelled`). Séance terminée : 409 `MEETING_ENDED` |
| POST | `/meetings/{id}/join` | A, animateur, participants | `{url, token}` : jeton LiveKit (JWT signé avec le secret de l'API) valable pour cette seule salle. Ouvert 15 minutes avant le début et jusqu'à 15 minutes après la fin (409 `MEETING_NOT_OPEN`, `MEETING_ENDED`, `MEETING_CANCELLED`, `MEETING_IN_PERSON`) ; visio non configurée : 503 `VIDEO_UNAVAILABLE`. La première entrée d'un participant vaut présence |

Précisions (étape 15) : LiveKit crée la salle à la première entrée, aucun appel au serveur LiveKit
n'est nécessaire. Le lien des notifications de séance mène à Mon parcours (entrepreneur) ou à
l'Accueil (équipe), avec `?seance={id}` qui ouvre le panneau de la séance.

Audience (étape 20) : `plan.audience` vaut `INVITED` (défaut : les personnes choisies), `COHORT`
(toute la cohorte : ses coachs et les porteurs de ses projets en cours, **y compris ceux qui la
rejoignent après la planification** ; `cohortId` obligatoire, sinon 422 `COHORT_REQUIRED`) ou
`PROJECT` (les porteurs du projet et les coachs de sa cohorte ; `enrollmentId` obligatoire, sinon
422 `PROJECT_REQUIRED`). L'audience est calculée à chaque lecture : elle donne accès à la séance,
à la salle, aux notifications et à la présence, en plus des `participantIds` nommés. La liste
`participants` de la réponse contient toute l'audience (sans l'animateur), avec sa présence.
`canEnter` dit si la personne est admise dans la salle (séance en ligne), quelle que soit l'heure :
l'écran calcule lui-même l'ouverture à partir de `joinOpensAt` et `endsAt` ; `canJoin` vaut
`canEnter` dans la fenêtre d'ouverture, au moment de la lecture.

Comme Google Meet (étape 20b) :

- **Façons de créer** : `kind` = `SCHEDULED` (défaut, planifiée), `INSTANT` (« Démarrer maintenant » :
  commence à l'instant, en visio, `plan.startsAt` facultatif) ou `LINK` (lien pour plus tard : sans
  horaire, valable 30 jours, absent des listes). Un lien pour plus tard ne prévient personne.
- **Débordement** : la salle reste ouverte jusqu'à 3 heures après la fin prévue (`closesAt`) ; on y
  entre et on y revient. `POST /meetings/{id}/end` (A, animateur) la termine pour tous (`endedAt`,
  statut `ENDED`, salle LiveKit fermée) ; ensuite 409 `MEETING_ENDED`.
- **Lien** : `joinCode` (« abc-defg-hij ») ; l'adresse `/r/{joinCode}` du front. Un membre attendu y
  entre comme d'habitude ; une personne extérieure passe par les routes publiques ci-dessous.
- **Personnes extérieures** (sans compte) : `guestEmails` à la création, ou `PUT /meetings/{id}/guests`
  `{emails}` (A, animateur ; 50 au plus) : chaque nouvelle adresse reçoit un lien personnel
  (`/r/{code}?invite=…`) qui fait entrer directement. `GET /meetings/{id}/guests`, `POST
  /meetings/{id}/guests/{guestId}/admit` et `/refuse` : l'animateur, l'admin et les coachs attendus
  (`canAdmit`). La réponse d'une séance porte `guests` (`INVITED`, `WAITING`, `ADMITTED`, `REFUSED`)
  pour qui peut faire entrer, vide sinon.

| Méthode | Chemin (public, hors structure) | Rôle |
|---|---|---|
| GET | `/api/v1/meeting-links/{code}` | Titre, horaires, structure, animateur, `joinable` ; `invited` avec `?invite=` valable |
| POST | `/api/v1/meeting-links/{code}/requests` | `{name, invite?}` → `{requestId, secret, status}` : `WAITING`, ou `ADMITTED` avec un lien personnel. 20 demandes par heure et par adresse IP ; 30 personnes en attente au plus (409 `WAITING_ROOM_FULL`) |
| POST | `/api/v1/meeting-links/{code}/requests/{id}/progress` | `{secret}` → `{status, joinOpensAt, url, token}` : `WAITING`, `REFUSED`, `CLOSED` ou `ADMITTED` (jeton LiveKit, identité `guest-…`, quand la salle est ouverte) |

### 8.9 Assistant IA (étape 27)

| Méthode | Chemin | Droits | Rôle |
|---|---|---|---|
| POST | `/assistant/chat` | A, C, E | Poser une question ; réponse en flux continu (`text/event-stream`) : `start` (`conversationId`, `title`, `label`), des `delta` (`text`), puis `done` ou `error` (`message` prêt à montrer). Corps : `message` (4 000 car.), `conversationId` pour continuer, `mode`, contexte facultatif `enrollmentId` ou `projectId`, `activityId` (activité de cohorte), `cohortId`. 40 questions par 10 minutes |
| GET | `/assistant/conversations` | A, C, E (les siennes) | Les 30 plus récentes, et `available` (modèle configuré) |
| GET | `/assistant/conversations/{id}` | propriétaire | Les messages |
| DELETE | `/assistant/conversations/{id}` | propriétaire | Supprimer |
| POST | `/assistant/actions/{id}/confirm` | propriétaire | Exécuter une action proposée, avec les droits normaux de la personne ; échec : statut `FAILED` et raison. Expirée (1 jour) ou déjà traitée : 409 `ACTION_CLOSED` |
| POST | `/assistant/actions/{id}/reject` | propriétaire | Refuser une action proposée |

- **Deux rôles.** Pour l'entrepreneur, un **tuteur** : il explique, pose des questions, donne des
  méthodes et des exemples d'autres secteurs, et ne rédige jamais un livrable à sa place. Pour
  l'équipe, un **assistant** qui ne s'appuie que sur les données de JAPPO et ne fait aucune action.
- **Modes** : `CHAT` (question libre), `EXPLAIN` (comprendre l'activité ouverte), `SUMMARY`
  (synthèse d'un projet), `FEEDBACK` (brouillon de retour sur un livrable, que le coach relit avant
  d'envoyer), `SESSION` (ordre du jour d'une séance de cohorte). Les deux derniers : équipe seulement (403).
- **Contexte** construit à chaque question par les services métier, avec leurs droits : le projet,
  son parcours et ses échéances, l'activité ouverte (consignes, ressources jointes, livrable et
  échanges), la cohorte, les prochaines séances. Un projet ou une cohorte hors périmètre : 404.
- **Modèle** : compatible OpenAI (`app.ai.base-url`, `app.ai.api-key`, `app.ai.model` ; variables
  `AI_LLM_*`), OpenRouter par défaut, sans « pensée » préalable (`app.ai.reasoning=false`) pour que
  le premier mot arrive vite. Le service `jappo-ai` n'est plus nécessaire.
- **Agent (étape 28).** En mode `CHAT`, le modèle peut appeler des outils : `planifier_seance`,
  `deplacer_seance`, `annuler_seance`, `envoyer_message` (canal d'un projet ou d'une cohorte,
  message privé), `relire_livrable` (valider ou demander une correction), `inviter_entrepreneur`,
  `marquer_activite_faite`. L'entrepreneur n'a que `envoyer_message` et `marquer_activite_faite`.
  Chaque appel est vérifié (droits, identifiants, dates) puis enregistré comme proposition
  (`ai_pending_action`) et envoyé dans le flux (`action` : `id`, `type`, `title`, `lines`, `status`,
  `expiresAt`) ; une proposition invalide revient au modèle avec la raison. Jusqu'à 5 tours par
  question, pour proposer plusieurs actions. Les messages d'une conversation portent leurs `actions`.
  Le contexte donne les identifiants nécessaires (participation, cohorte, activité, membre, séance).
- **Documents** : le texte des PDF, Word, PowerPoint et Excel (15 000 caractères au plus) des
  livrables rendus et des ressources jointes à l'activité ouverte est lu (modules Tika).
- Plus tard : quota selon l'abonnement (`ai_usage`).

### 8.10 Abonnement, notifications

| Méthode | Chemin | Droits | Rôle |
|---|---|---|---|
| GET | `/subscription` | A | Période courante, plan, limites, historique des périodes et paiements |
| POST | `/subscription/checkout` | A | Démarrer un paiement pour un plan ; renvoie l'adresse PayDunya |
| GET | `/notifications` | M | Ses notifications, `unread=true` ; tri `createdAt` |
| POST | `/notifications/{id}/read` | destinataire | Marquer comme lue |
| POST | `/notifications/read-all` | M | Tout marquer comme lu |
| GET | `/notifications/unread-count` | M | Nombre de non lues (la pastille de la cloche) |

Précisions (étape 10) :

- Les modules publient des faits (`DeliverableEvent`, `InvitationAcceptedEvent`) ; le module
  Notifications choisit les destinataires, applique les préférences et enregistre les
  notifications **dans la transaction de l'action**. La cloche est prévenue en temps réel
  (`notification.created`) une fois la transaction validée.
- Destinataires : livrable rendu → coachs de la cohorte (à défaut, les admins) ; correction,
  validation, réouverture → porteurs ; message → porteurs, coachs de la cohorte et personnes ayant
  écrit dans le fil ; invitation acceptée → la personne qui a invité. Jamais l'auteur de l'action.
- Chaque notification fige son contenu (`payload` : `title`, `excerpt`, `project`, `link.path`,
  `link.query`, `subject`). Le lien dépend du destinataire : Mon parcours pour un porteur, la
  cohorte pour un coach.
- **Emails par file d'envoi** (« outbox ») : une tâche, chaque minute, envoie ce qui est dû ; une
  panne SMTP ne fait jamais échouer l'action (5 essais). Les messages d'un fil partent groupés :
  10 minutes d'attente, et tout ce qui arrive entre-temps part dans le même email.
- Préférences : `GET/PUT /me/notification-preferences`, par type, « dans JAPPO » et « par email ».

### 8.11 Console de la plateforme (étape 39, préfixe `/api/v1/admin`)

Réservée à l'équipe de la plateforme : **SA** (super-admin) et **SP** (support, rôle `SUPPORT` de
`user_account.platform_role`). Lectures en SQL direct à travers toutes les structures, mais seulement
des comptes, des structures et des chiffres : **aucun contenu d'accompagnement** (décision D9).
Chaque action est notée au journal `platform_audit` (qui, quoi, cible, motif).

| Méthode | Chemin | Droits | Rôle |
|---|---|---|---|
| GET | `/overview` | SA, SP | Structures (suspendues, nouvelles sur 30 jours, sans connexion d'un membre depuis 30 jours), comptes (actifs sur 7 et 30 jours, nouveaux), séances du mois, jetons d'IA du mois (mois civil à Dakar) |
| GET | `/organizations?q=` | SA, SP | Les 200 plus récentes : admin et son email, membres, programmes, projets, dernière connexion d'un membre |
| GET | `/organizations/{id}` | SA, SP | Profil, chiffres, membres (nom, email, rôle, dernière connexion), 20 dernières actions de la console |
| POST | `/organizations/{id}/suspend` | SA | Motif obligatoire (`reason`, 500 caractères) ; les membres reçoivent 403 `ORGANIZATION_SUSPENDED` |
| POST | `/organizations/{id}/reactivate` | SA | Motif facultatif |
| GET | `/accounts?q=` | SA, SP | Les 50 plus récents ; nom ou email |
| GET | `/accounts/{id}` | SA, SP | Compte, structures et rôles, 20 dernières actions de la console |
| POST | `/accounts/{id}/password-reset` | SA, SP | Lien pour un nouveau mot de passe, dans la langue de la personne ; 409 `ACCOUNT_BLOCKED` |
| POST | `/accounts/{id}/verification` | SA, SP | Renvoyer l'email de vérification ; 409 `NOTHING_TO_VERIFY` si déjà vérifié ou bloqué |
| POST | `/accounts/{id}/block`, `/unblock` | SA | Bloquer (motif obligatoire ; sessions coupées) ou débloquer. Pas soi-même (403) ; un membre de l'équipe est d'abord retiré de l'équipe (409 `PLATFORM_STAFF`) |
| PUT | `/accounts/{id}/platform-role` | SA | `{role: USER, SUPPORT ou SUPER_ADMIN, reason?}` ; pas soi-même ; 409 `LAST_SUPER_ADMIN` |
| GET | `/team` | SA, SP | Les comptes de l'équipe |
| GET | `/audit?page=` | SA, SP | Journal, par pages de 50 |

Plus tard, avec le paiement : plans (`/plans`, archiver) et attribution d'un plan à la main
(`PUT /organizations/{id}/subscription`, `source = ADMINISTRATION`).

### 8.12 Hors API métier

| Chemin | Rôle |
|---|---|
| `GET /actuator/health` | Santé (public, sans détail) |
| `/api/v1/openapi.json` | Description OpenAPI |
| `/swagger-ui` | Documentation interactive, **en profil `dev` uniquement** |
| `/ws` | WebSocket (§ 7) |

### 8.13 Messagerie (étape 19)

Canaux à la manière de Slack. **Cohorte** : ses coachs et les porteurs de ses projets en cours ;
**projet** : ses porteurs et les coachs de sa cohorte (tous deux créés tout seuls) ; **thématique** :
créé par l'admin (pour une cohorte ou toute la structure) ou par un coach (pour une de ses cohortes) ;
**privé** : deux membres. L'admin lit tous les canaux, sauf les conversations privées des autres. Les
audiences se calculent : rien à tenir à jour quand un projet entre ou sort d'une cohorte.

| Méthode | Chemin | Droits | Rôle |
|---|---|---|---|
| GET | `/channels` | M | Ses canaux (créés au besoin), avec `unread` et le dernier message (`last`) |
| GET | `/channels/{id}`, `/channels/{id}/members` | audience | Un canal ; qui le lit |
| POST | `/channels` | A, C·c | Canal thématique `{name, description, cohortId}` (un coach : `cohortId` d'une de ses cohortes, sinon 422 `COHORT_REQUIRED`) |
| POST | `/channels/{id}/archive` | A, auteur | Archiver un canal thématique |
| POST | `/channels/direct` | M | Conversation privée `{memberId}`, retrouvée ou créée ; un entrepreneur écrit à l'équipe et aux entrepreneurs de ses cohortes (sinon 404) |
| GET | `/chat/contacts` | M | À qui l'on peut écrire |
| POST | `/channels/{id}/read` | audience | Lu jusqu'à maintenant |
| GET | `/channels/{id}/messages` | audience | Ordre chronologique : `limit` (50) messages avant `before`, ou ceux créés, modifiés ou supprimés après `after` |
| POST | `/channels/{id}/messages` | audience | `{body, fileId, resourceId}` : texte (4 000 caractères), fichier téléversé, ressource que l'on voit ; événement `chat.message` à l'audience. En-tête `Idempotency-Key` facultatif (64 car.) : un message écrit hors ligne puis renvoyé avec la même clé n'est créé qu'une fois (le message existant est renvoyé) |
| PATCH | `/messages/{id}` | auteur | Modifier ; événement `chat.message.updated` |
| DELETE | `/messages/{id}` | auteur, A | Supprimer (le message reste, vidé) |
| GET | `/channels/{id}/files` | audience | Fichiers et ressources partagés, les plus récents d'abord |
| GET | `/messages/{id}/file` | audience | Le fichier joint, ou celui de la ressource partagée |

### 8.14 Rapports pour les bailleurs (étape 22)

| Méthode | Chemin | Droits | Rôle |
|---|---|---|---|
| GET | `/cohorts/{id}/report` | A, C·c | Rapport d'une cohorte : `summary`, `projects`, `meetings` (séances tenues), `steps` |
| GET | `/cohorts/{id}/report/export` | A, C·c | `format=xlsx` (défaut) ou `csv` ; fichier `rapport-{nom}-{date}.{ext}` |
| GET | `/programs/{id}/report` | A, C | Toutes les cohortes du programme (un coach : les siennes) |
| GET | `/programs/{id}/report/export` | A, C | Comme pour une cohorte |
| POST | `/cohorts/{id}/report/narrative`, `/programs/{id}/report/narrative` | comme le rapport | Synthèse rédigée par l'assistant à partir des seuls chiffres du rapport, en flux continu (`delta`, puis `done` ou `error`) ; rien n'est enregistré |
| POST | `/cohorts/{id}/report/export`, `/programs/{id}/report/export` | comme le rapport | `{format, narrative}` : l'export, avec la synthèse relue en première feuille Excel (« Synthèse rédigée ») |

- `summary` : projets suivis et leurs issues (`inProgress`, `completed`, `promoted`, `onHold`,
  `dropped`), avancement moyen des projets en cours, projets en retard, livrables attendus, rendus
  (y compris à corriger) et validés, séances tenues, heures d'accompagnement collectif, taux de
  présence (présents / attendus, animateur exclu).
- Une séance compte si elle a commencé et n'est pas annulée ; les liens pour plus tard ne comptent
  pas. Un projet est « présent » à une séance si l'un de ses porteurs y est venu.
- Excel : feuilles Synthèse, Projets, Séances, Étapes (en-tête figé, filtres, vraies dates et
  pourcentages). CSV : la liste des projets, séparateur « ; », UTF-8 avec BOM, formules neutralisées.
- Calculé à la demande sur les données de suivi : rien n'est stocké.

---

### 8.15 Support (étape 40)

Une demande d'aide n'appartient à aucune structure : seule l'équipe de la plateforme (support,
super-admin) la voit. L'admin d'une structure ne voit pas les demandes de ses membres.

| Méthode | Route | Qui | Effet |
|---|---|---|---|
| POST | `/support/requests` | connecté | catégorie (`QUESTION`, `BUG`, `ACCOUNT`, `BILLING`, `SUGGESTION`, `OTHER`), sujet, description ; l'écran ajoute la structure et la page ouvertes. Email à l'équipe |
| POST | `/support/contact` | public | même chose sans compte (nom, email, langue). Limité par IP et par email ; réponses par email |
| GET | `/support/requests` | connecté | mes demandes |
| GET | `/support/requests/{id}` | demandeur | la demande et son fil, sans les notes internes (404 pour une autre personne) |
| POST | `/support/requests/{id}/messages` | demandeur | répondre ; une demande réglée ou en attente revient à l'équipe |
| POST | `/support/requests/{id}/resolve` | demandeur | « mon problème est réglé » |
| GET | `/admin/support?status=&mine=&q=` | équipe | file : sans `status`, tout sauf `RESOLVED` |
| GET | `/admin/support/count` | équipe | nombre de demandes `OPEN` |
| GET | `/admin/support/{id}` | équipe | la demande et tout son fil, notes internes comprises |
| POST | `/admin/support/{id}/messages` | équipe | `{body, internal}` : réponse (email à la personne, état `WAITING`) ou note interne |
| PUT | `/admin/support/{id}/assignee` | équipe | `{assigneeId}` (un membre de l'équipe, ou null) |
| PUT | `/admin/support/{id}/status` | équipe | `OPEN`, `IN_PROGRESS`, `WAITING`, `RESOLVED` |

### 8.16 Coach indépendant (étape 41)

Un coach indépendant n'a pas de rôle à part : c'est une structure de type `COACH` dont il est
l'admin. Il fait donc tout ce que fait une structure (programmes, cohortes, séances, rapports).

| Méthode | Route | Qui | Effet |
|---|---|---|---|
| POST | `/auth/signup` | public | `kind` : `ORGANIZATION` (défaut) ou `COACH`. Pour `COACH`, `organizationName` est facultatif (par défaut prénom et nom) |
| POST | `/coach-space` | connecté | `{name}` facultatif : un compte existant (coach d'une structure, par exemple) ouvre son propre espace ; 409 `COACH_SPACE_EXISTS` s'il en a déjà un. Rend `{organizationId, organizationSlug}` |

- `GET /me` : chaque appartenance porte `organizationType`, pour afficher « Coach indépendant ».
- Le type `COACH` ne se choisit ni ne se quitte dans le profil de la structure.

### 8.17 Profil public d'un coach (étape 42)

| Méthode | Route | Qui | Effet |
|---|---|---|---|
| GET | `/orgs/{orgId}/coach-profile` | admin d'un espace `COACH` | le profil, ou un brouillon (`saved: false`) tiré de l'espace ; 404 dans une structure classique. Donne aussi `specialityOptions` et `languageOptions` |
| PUT | `/orgs/{orgId}/coach-profile` | admin d'un espace `COACH` | tout le profil : `slug`, `headline`, `bio`, `city`, `countryCode`, `specialities` (5 au plus), `languages`, `online`, `onsite`, `whatsapp`, `linkedinUrl`, `published` |
| GET | `/public/coaches/{slug}` | public | la page du coach ; 404 si non publiée, masquée ou espace suspendu |
| GET | `/public/coaches/{slug}/photo` | public | la photo : le logo de l'espace |

- `slug` : minuscules, chiffres et tirets, 3 à 60 caractères, unique sur la plateforme (409 `SLUG_TAKEN`).
- Publier demande une accroche, une spécialité et au moins un format (en ligne, présentiel).
- Spécialités : `IDEATION`, `BUSINESS_MODEL`, `MARKETING`, `SALES`, `FINANCE`, `FUNDRAISING`, `LEGAL`,
  `DIGITAL`, `PRODUCT`, `PITCH`, `LEADERSHIP`, `HR`, `IMPACT`, `AGRIBUSINESS`. Langues : `fr`, `en`,
  `wo`, `ff`, `ar`, `pt`, `es`, `mg`, `sw`.

### 8.18 Offres et créneaux d'un coach (étape 43)

Une offre est un atelier en groupe (`WORKSHOP`), une séance individuelle (`ONE_TO_ONE`, toujours une
place) ou un programme (`PROGRAM`, dont les créneaux sont les dates de démarrage). Elle naît en
brouillon (`DRAFT`), se publie (`PUBLISHED`) ou s'archive (`ARCHIVED`). Le prix est affiché, pas
encore payé ; null ou 0 : gratuit. Heures en UTC.

| Méthode | Route | Qui | Effet |
|---|---|---|---|
| GET | `/orgs/{orgId}/offers` | admin d'un espace `COACH` | les offres, avec `upcomingSlots` et `nextAt` |
| POST | `/orgs/{orgId}/offers` | idem | `{kind, title, summary, description, online, location, durationMinutes, priceAmount, currency, capacity}` ; `location` obligatoire hors ligne ; `slug` tiré du titre |
| GET, PUT | `/orgs/{orgId}/offers/{id}` | idem | l'offre et tous ses créneaux ; PUT : mêmes champs sauf `kind`. Les créneaux à venir suivent `capacity` (jamais sous les places prises) |
| PUT | `/orgs/{orgId}/offers/{id}/status` | idem | `{status}` |
| POST | `/orgs/{orgId}/offers/{id}/slots` | idem | `{startsAt: [...]}`, 52 au plus, dans le futur ; la fin vient de la durée ; un début déjà présent est ignoré |
| DELETE | `/orgs/{orgId}/offers/{id}/slots/{slotId}` | idem | supprimé s'il n'a jamais eu de réservation, annulé sinon (§ 8.19) |
| GET | `/public/offers/{slug}` | public | l'offre publiée, son coach (`coach.slug` nul si sa page n'est pas publiée) et ses créneaux à venir avec `seatsLeft` |

`GET /public/coaches/{slug}` donne aussi `offers` : ses offres publiées, avec `nextAt` (prochaine date
où il reste de la place).

### 8.19 Réservations (étape 44)

On réserve une date d'une offre publiée **avec son compte** (depuis l'étape 52 ; il se crée dans la
réservation, § 8.1 `quick-signup` ou Google) : nom, WhatsApp et message facultatifs, l'adresse est
celle du compte. Gratuite, la réservation est confirmée tout de suite ; payante, elle est
`PENDING_PAYMENT` et la place est gardée 10 minutes (`holdUntil`) en attendant le paiement (§ 8.25). La place se prend de façon atomique (`seats_taken < capacity`, dans
la même requête) ; `idempotencyKey`, tirée par le navigateur à l'ouverture du formulaire, fait qu'un
double envoi rend la même réservation. La personne reçoit un email avec un lien personnel
(`/reservation/{token}`, secret haché en base) pour consulter ou annuler, jusqu'à 24 h avant le
début. Le coach reçoit un email à chaque réservation et à chaque annulation.

| Méthode | Route | Qui | Effet |
|---|---|---|---|
| POST | `/offers/{slug}/bookings` | connecté, 20 par heure et par IP | `{slotId, name, phone?, note?, locale?, idempotencyKey}` → 201 et la réservation (`status`, `amount`, `currency`, `holdUntil`, `paidAt`), avec `cancelToken` seulement quand elle est confirmée tout de suite (gratuite). Une réservation en attente pour la même date est reprise. 409 `SLOT_FULL`, `SLOT_UNAVAILABLE` (annulée ou passée), `ALREADY_BOOKED` (même email, même date) |
| GET | `/public/bookings/{token}` | public | la réservation : offre, date, lieu, coach, `status`, `cancellable`, `cancellableUntil` |
| POST | `/public/bookings/cancel` | public | `{token}` ; la place se libère. 409 `TOO_LATE` à moins de 24 h |
| GET | `/orgs/{orgId}/offers/{id}/bookings` | admin d'un espace `COACH` | les réservations de l'offre, annulées comprises, avec la date du créneau |
| DELETE | `/orgs/{orgId}/offers/{id}/bookings/{bookingId}` | idem | le coach retire une réservation : la place se libère, la personne est prévenue |

Annuler un créneau qui a des réservations les annule toutes (`cancelledBy: COACH`) et prévient
chaque personne, avec le lien des autres dates. Pour un programme, le coach invite ensuite les
personnes inscrites dans son espace avec la route d'invitation habituelle (§ 8.2, rôle `PARTICIPANT`).

### 8.20 Annuaire des coachs (étape 45)

L'annuaire public (`/coachs`) liste les coachs dont la page est publiée et leurs accompagnements
publiés, sans compte. Les filtres sont facultatifs et se combinent : `q` (nom, activité, accroche,
titre d'offre ; accents ignorés), `speciality`, `language`, `country` (code ISO), `format`
(`ONLINE` ou `ONSITE`), `free=true` (au moins une offre gratuite), et pour les offres `kind`.
Le numéro WhatsApp du coach n'est plus exposé : on lui écrit dans JAPPO (§ 8.21).

| Méthode | Route | Qui | Effet |
|---|---|---|---|
| GET | `/public/coaches` | public | les coachs : profil, nombre d'offres, prix d'appel (`fromPrice`, `fromCurrency`), `hasFree`, `freeIntro`, prochaine date (`nextAt`) |
| GET | `/public/offers` | public | les offres publiées, avec leur coach et leur prochaine date |
| GET | `/admin/coaches?q=` | console (support, super-admin) | tous les profils de coach, masqués compris |
| GET | `/admin/coach-offers?q=` | idem | toutes les offres |
| PUT | `/admin/coaches/{id}/hidden` | idem | `{hidden, reason?}` : retire (ou rétablit) la page publique d'un coach ; tracé dans le journal de la plateforme |
| PUT | `/admin/coaches/{id}/featured` | idem | `{until, reason?}` : met le coach « à la une » de l'annuaire jusqu'à `until` (au plus 92 jours, 422 `FEATURED_UNTIL` sinon) ; `until` vide le retire ; tracé (`COACH_FEATURED`, `COACH_UNFEATURED`) |
| PUT | `/admin/coach-offers/{id}/hidden` | idem | même chose pour une offre |

### 8.21 Échanges avec un coach (étape 45b)

Pour discuter avec un coach il faut un compte (la réservation, elle, reste sans compte). Un
entrepreneur peut ouvrir un compte seul : `POST /auth/signup` avec `kind: ACCOUNT`, sans nom de
structure. Un échange par personne et par coach ; les emails de notification ne reprennent pas le
contenu des messages, seulement un lien vers l'échange. Messages de 4 000 caractères au plus ; les
300 derniers sont renvoyés. Ouvrir un fil le marque comme lu pour celui qui le lit.

| Méthode | Route | Qui | Effet |
|---|---|---|---|
| GET | `/coach-conversations` | toute personne connectée | ses échanges : coach, dernier message, `unread`, `blocked` |
| POST | `/coach-conversations` | idem, 20 par jour | `{coachSlug, body}` → 201 `{id}` ; ajoute le message à l'échange s'il existe déjà. 409 `OWN_SPACE` (membre de l'espace du coach), 403 si bloqué |
| GET | `/coach-conversations/{id}` | la personne | le fil et ses messages |
| POST | `/coach-conversations/{id}/messages` | idem, 60 par heure | `{body}` → 204 ; 403 si le coach l'a bloquée. En-tête `Idempotency-Key` facultatif : un renvoi avec la même clé (file hors ligne) n'enregistre rien de plus |
| GET | `/orgs/{orgId}/inquiries` | admin d'un espace `COACH` | les demandes reçues : personne (nom, email), dernier message, `unread`, `blocked` |
| GET | `/orgs/{orgId}/inquiries/unread` | idem | `{count}` : la pastille « Demandes » |
| GET | `/orgs/{orgId}/inquiries/{id}` | idem | le fil et ses messages |
| POST | `/orgs/{orgId}/inquiries/{id}/messages` | idem, 300 par heure | `{body}` → 204 ; la personne reçoit un email. En-tête `Idempotency-Key` facultatif : un renvoi avec la même clé (file hors ligne) n'enregistre rien de plus |
| PUT | `/orgs/{orgId}/inquiries/{id}/blocked` | idem | `{blocked}` : la personne ne peut plus écrire (ou de nouveau) |

### 8.22 Espace de l'entrepreneur (étape 46)

Une personne connectée sans structure arrive sur `/moi` : ses séances, ses échanges, des coachs
suggérés. Sa fiche projet (secteur, stade, besoins) est montrée au coach dans ses demandes : le
champ `project` de `GET /orgs/{orgId}/inquiries` et du fil, `null` tant que la personne n'a pas
répondu. Les réservations sont retrouvées par l'adresse email du compte, y compris celles faites
avant d'avoir un compte (la connexion exige une adresse vérifiée). Avis et suggestions : § 8.23.

| Méthode | Route | Qui | Effet |
|---|---|---|---|
| GET | `/me/client-profile` | toute personne connectée | sa fiche projet ; `onboarded` faux tant qu'elle ne l'a pas enregistrée une fois |
| PUT | `/me/client-profile` | idem | `{projectName, summary, sector, stage, needs[], city, countryCode}` ; codes : `sector` (AGRICULTURE, FOOD, TECH…), `stage` (IDEA, LAUNCH, GROWTH), `needs` = codes de spécialité, 3 au plus. 422 si un code est inconnu |
| GET | `/me/bookings` | idem | ses réservations : offre, coach, créneau, `status`, `cancelledBy`, `cancellableUntil` (début − 24 h) |
| POST | `/me/bookings/{id}/cancel` | idem | 204 ; 404 si la réservation n'est pas à son adresse, 409 `TOO_LATE` à moins de 24 h. Le coach est prévenu |
| GET | `/me/favorite-coaches` | idem | les slugs des coachs gardés en favori |
| PUT | `/me/favorite-coaches/{slug}` | idem | 204, sans effet si déjà en favori ; 404 si la page du coach n'est pas publiée |
| DELETE | `/me/favorite-coaches/{slug}` | idem | 204 |

### 8.23 Avis, annuaire par pages, coachs proposés (étape 47)

Comme Malt ou Airbnb : une personne qui a réservé une séance **passée et non annulée** donne une note
de 1 à 5 et un mot facultatif, une fois par réservation. L'avis est public, signé du prénom et de
l'initiale du nom (jamais l'adresse). L'équipe de la plateforme peut le masquer : il ne compte plus
dans la note. Le coach reçoit un email à chaque avis.

| Méthode | Route | Qui | Effet |
|---|---|---|---|
| POST | `/me/bookings/{id}/review` | toute personne connectée | `{rating 1..5, comment ≤ 1000}` → 201 `{id, rating}`. 422 `rating` RANGE ou `comment` TOO_LONG ; 404 si la réservation n'est pas à son adresse ; 409 `NOT_REVIEWABLE` (annulée), `TOO_EARLY` (pas finie), `ALREADY_REVIEWED`. 20 avis par jour au plus |
| GET | `/me/bookings` | idem | chaque réservation porte en plus `myRating` (sa note ou null) et `reviewable` |
| GET | `/me/suggested-coaches` | idem | 6 coachs `{coach, reason, codes[]}` : `reason` = NEED (`codes` = besoins de la fiche couverts), SECTOR (`codes` = [secteur]), TOP_RATED, ou null |
| GET | `/me/favorite-coaches/cards` | idem | les cartes (même forme que l'annuaire) des coachs favoris encore publiés, dans l'ordre des favoris |
| GET | `/public/coaches/{slug}/reviews` | public | `{average, count, items[{id, author "Prénom I.", rating, comment, at, offerTitle}]}`, 30 avis au plus, les plus récents d'abord |
| GET | `/public/coaches`, `/public/offers` | public | désormais par pages : `page` (0…), `size` (12 par défaut, 100 au plus ; 422 au-delà) ; réponse `{items, page{number, size, totalElements, totalPages}}`. Chaque carte porte `rating` (moyenne ou null) et `reviewCount`. Ordre des coachs : avec offres, puis avec une date à venir, puis note × min(nombre d'avis, 10), puis les plus récents |
| GET | `/public/coach-countries` | public | codes ISO des pays des coachs publiés (filtre « Pays ») |
| GET | `/public/featured-coaches` | public | coachs à la une choisis par l'équipe JAPPO (au plus 10), chacun avec `proof` |
| GET | `/public/agenda` | public | dates à venir des ateliers et programmes publiés, dans l'ordre, avec `seatsLeft` et l'offre ; mêmes filtres que `/public/offers` |
| GET | `/admin/coach-reviews?q=` | équipe de la plateforme | les 300 avis les plus récents, masqués d'abord |
| PUT | `/admin/coach-reviews/{id}/hidden` | idem | `{hidden, reason}` → 204 ; au journal (`REVIEW_HIDDEN`, `REVIEW_SHOWN`) |

Confirmation de l'adresse : `POST /auth/email/verify` **ouvre désormais une session** (200, même
réponse que `/auth/login`, cookie de renouvellement compris) : le lien reçu prouve que la boîte est
à la personne, elle n'a plus à se connecter ensuite. La connexion par mot de passe exige toujours une
adresse vérifiée : les réservations et les avis sont retrouvés par l'adresse du compte.

### 8.24 Images de couverture (étape 48)

Comme Fiverr : chaque offre et chaque page de coach peut porter une image, montrée en haut de sa
carte dans l'annuaire et de sa page. C'est une photo déjà téléversée (`POST /orgs/{orgId}/files`),
PNG, JPEG ou WebP (type lu sur le contenu), 3 Mo au plus ; sinon 422 `fileId` IMAGE ou SIZE. Sans
image, l'écran montre une illustration du thème (spécialité principale du coach, sinon type de
l'offre), servie par le front-end.

| Méthode | Route | Qui | Effet |
|---|---|---|---|
| PUT / DELETE | `/orgs/{orgId}/offers/{id}/cover` | admin d'un espace de coach | `{fileId}` → l'offre ; DELETE la retire |
| GET | `/orgs/{orgId}/offers/{id}/cover` | idem | l'image, même en brouillon (pas de cache) |
| PUT / DELETE | `/orgs/{orgId}/coach-profile/cover` | idem | `{fileId}` → le profil ; 409 `NOT_SAVED` si le profil n'a jamais été enregistré |
| GET | `/orgs/{orgId}/coach-profile/cover` | idem | l'image, même avant publication |
| GET | `/public/offers/{slug}/cover`, `/public/coaches/{slug}/cover` | public | l'image d'une offre ou d'une page publiée, 404 sinon ; gardée un jour par le navigateur |

Les réponses des offres (coach et public), du profil, de la page publique et des cartes de
l'annuaire portent `coverKey` : null sans image, sinon une courte version à ajouter à l'adresse
(`?v=`) pour que le navigateur reprenne la nouvelle image quand elle change. Les cartes d'offres de
l'annuaire portent aussi `speciality`, la spécialité principale du coach, pour choisir
l'illustration.

### 8.25 Paiement des réservations (étape 52)

Comme sur une billetterie, on paie dans JAPPO : mobile money (le téléphone reçoit une demande à
valider) ou carte. Le prestataire est derrière une interface (`PaymentProvider`) ; tant que les vrais
ne sont pas branchés, un prestataire factice (`FAKE`) confirme 3 secondes après le début, et refuse
un numéro qui finit par `0000`. La réservation n'est confirmée qu'une fois payée : la confirmation
part alors avec le reçu (montant, référence du paiement) et le lien d'annulation, et le coach est
prévenu. Le coach ne voit pas les réservations en attente.

| Méthode | Route | Qui | Effet |
|---|---|---|---|
| POST | `/me/bookings/{id}/payments` | la personne qui a réservé | `{method: MOBILE_MONEY \| CARD, phone?, idempotencyKey}` → 201 et le paiement `PENDING` (`id`, `status`, `failureCode`, `amount`, `currency`, `bookingStatus`, `holdUntil`) ; un paiement déjà en cours est rendu tel quel, et la place est gardée 5 minutes de plus. 422 `phone` en mobile money, 409 `ALREADY_PAID`, `NOT_PAYABLE` ou `HOLD_EXPIRED`, 404 pour la réservation d'un autre |
| GET | `/me/payments/{id}` | idem | où en est le paiement : `PENDING`, `SUCCEEDED` ou `FAILED` (`failureCode` : `DECLINED`…). L'écran le demande toutes les 2 secondes |

Une place gardée et pas payée à temps est libérée (`EXPIRED`) par une tâche toutes les 30 secondes,
sauf si un paiement a commencé il y a moins de 30 minutes. Un paiement qui réussit en retard reprend
une place s'il en reste ; sinon, ou si la réservation a été annulée entre-temps, il est marqué
`refund_due` pour être remboursé (étape 54). Retrouver un paiement par le numéro de mobile money,
pour l'équipe, passe par `PaymentReads`.

## 9. Correspondance écrans ↔ routes

Chaque écran charge l'essentiel en **une** requête ; les panneaux en chargent une de plus.

| Écran ou panneau | Requête principale |
|---|---|
| Accueil | `GET /home` |
| Programme, Vue d'ensemble | `GET /programs/{id}/dashboard` |
| Programme, Contenu | `GET /programs/{id}/content` |
| Mon parcours | `GET /my-journey` |
| Projets | `GET /projects?…` |
| Document | `GET /enrollments/{eid}/deliverables/{caid}/draft` + `GET /document-templates` (en cache) |
| Paramètres | `GET ''`, `GET /members`, `GET /invitations`, `GET /subscription` (une par section) |
| Panneau Cohorte | `GET /cohorts/{id}` + `GET /cohorts/{id}/enrollments` |
| Panneau Projet | `GET /projects/{id}` |
| Panneau Livrable | `GET …/deliverables/{caid}` + `GET …/comments` |
| Barre latérale | `GET /programs`, `GET /me` |
| Recherche ⌘K | `GET /search?q=` (à la frappe, après une courte pause) |

---

## 10. OpenAPI et contrat

- Documentation générée par springdoc à partir du code, servie en `/api/v1/openapi.json`.
- Chaque route documente : ses droits (dans la description, avec la notation du § 3.1), ses
  paramètres de filtre et de tri, ses réponses d'erreur possibles avec leur `code`.
- Le front-end **génère ses types TypeScript** depuis ce fichier (`openapi-typescript`) : un
  changement de contrat casse la compilation du front-end au lieu de casser l'écran.
- Un test vérifie que le fichier OpenAPI généré ne change que volontairement (comparaison avec la
  version enregistrée dans le dépôt).

---

## 11. Organisation du code back-end

Un paquet par module, chacun découpé de la même façon :

```
sn.jappo.<module>/
  api/        contrôleurs (aucune logique : validation, appel du service, réponse)
  api/dto/    requêtes et réponses (records Java, validés)
  app/        services (règles métier, transactions) et politique d'accès
  domain/     entités et dépôts Spring Data
  read/       requêtes de lecture calculées (SQL natif autorisé ici seulement, § 15.1 du modèle)
```

Modules : `auth`, `organization` (structure, membres, invitations), `program`, `cohort`,
`project` (projets, participations, progression), `deliverable`, `resource` (ressources,
fichiers), `meeting`, `ai`, `billing` (plans, abonnements, paiements), `notification`, `admin`,
et `shared` (classe de base des entités, erreurs, sécurité, pagination).

Des tests d'architecture (ArchUnit) vérifient : contrôleurs sans dépôt ni logique, SQL natif
seulement dans `read/`, entités héritant de la classe de base, `@Valid` sur chaque corps de
requête, `@Authorize` sur chaque route.

---

## 12. Changements par rapport à l'API actuelle

| Avant | Après |
|---|---|
| ~200 routes, 36 contrôleurs, nommage mélangé (`/mon-parcours`, `/suivi`, `/progression`) | ~140 routes, un nommage unique |
| Structure active dans l'en-tête `X-Structure-Id` | Dans le chemin `/orgs/{orgId}` |
| 4 syntaxes de droits, contrôles dans certains contrôleurs | `@Authorize(Action)` + une politique par module, testées par une matrice |
| Erreurs de 6 formes différentes | Problem Details partout, codes stables |
| Pagination dans 4 fichiers | Pagination, filtres et tris homogènes sur toutes les listes |
| JWT 24 h dans `localStorage` | Jeton d'accès 15 min en mémoire + renouvellement en cookie httpOnly, révocable |
| WebSocket sans authentification, canaux devinables | Connexion authentifiée, destination personnelle uniquement |
| Fichiers servis par chemin | Téléchargement par l'objet qui les contient, avec ses droits |
| Routes de test en production | Supprimées |

---

## 13. Décisions

| # | Question | Décision |
|---|---|---|
| Q1 | `jappo-voice` est appelé directement par le front-end, sans authentification. | **Désactivé en production** jusqu'à son remplacement. Le front-end masque les fonctions vocales quand l'adresse du service n'est pas configurée. En local, il reste utilisable. |
| Q2 | Base des URL `type` des erreurs. | Variable d'environnement **`APP_ERROR_BASE_URL`**, sans valeur par défaut liée à un domaine : non définie, `type` vaut `about:blank` (§ 5). |
| Q3 | Durées des jetons. | **15 minutes** (accès) et **14 jours** (renouvellement), réglables par variables d'environnement (`JWT_ACCESS_TTL`, `JWT_REFRESH_TTL`). |
