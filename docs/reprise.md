# Reprendre le travail sur JAPPO

Point d'étape au 5 décembre 2026, pour reprendre la refonte sans rien perdre (nouvelle session,
nouveau compte, nouvel ordinateur). Les autres documents de référence : [produit.md](produit.md),
[modele-donnees.md](modele-donnees.md), [api.md](api.md), [feuille-de-route.md](feuille-de-route.md)
et, côté front, `jappo-frontend/docs/design-system.md`.

## Où on en est

La refonte avance par étapes numérotées : une branche `refonte/<n>-<nom>` par étape, dans chaque
dépôt (`jappo-backend`, `jappo-frontend`). Chaque étape part de la précédente. **Rien n'est poussé :
tout est dans les dépôts locaux.**

Branche en cours, dans les deux dépôts : **`refonte/38-stabilisation`** (depuis 37).

| Étapes | Contenu | État |
|---|---|---|
| 6 à 14 | Accès et structure, programmes, cohortes, livrables, notifications, fiche projet, accueil, écran Projets, recherche ⌘K | faites |
| 15, 20, 20b | Séances en visio (LiveKit), salle façon Google Meet, invités extérieurs | faites |
| 16, 18 | Bibliothèque de ressources, ressources de l'entrepreneur | faites |
| 17, 29 | Mon parcours en carte, accueil de l'entrepreneur (première version) | faites |
| 19 | Messagerie (canaux de cohorte, de projet, messages privés) | faite |
| 22 | Rapports pour les bailleurs (Excel, CSV) | faite |
| 27, 28, 30 | Assistant IA (tuteur, agent qui propose des actions à confirmer, fournisseur de secours) | faites |
| 31, 34, 35, 36 | Back-end sans cycles, découpage des composants, couleurs lagon, filtres en pastilles | faites |
| 23, 25, 26 | Activités propres à une cohorte, réglages de la structure, finitions des livrables | faites, **à faire valider** |
| 37 | JAPPO en français et en anglais (écrans, serveur, choix de la langue) | faite, **à faire valider** |
| 38 | Stabilisation : emails affichés dans le terminal (`MAIL_MODE`), structure vitrine (`APP_DEMO_SHOWCASE=true`), alertes « à relire » de la cohorte | en cours |

### Étape 37 en bref

- Front : Transloco, textes dans `public/i18n/fr.json` et `en.json`, aides `t()`, `tp()`
  (pluriels), `translatedRecord`, `localDateFormat` dans `core/i18n/i18n.ts`.
  `npm run check:i18n` signale les textes encore en dur et les clés manquantes.
- Serveur : `shared/i18n` (`Messages`, `Text`, `Moment`, `Languages`), textes dans
  `src/main/resources/i18n/messages.properties` et `messages_en.properties`. `MessagesTest` vérifie
  les clés et interdit les messages d'erreur en dur.
  - Erreurs dans la langue de la requête (en-tête `Accept-Language` envoyé par l'écran).
  - Emails dans la langue du destinataire (son compte, sinon la langue par défaut de la structure).
  - Notifications rangées en clés et lues dans la langue de chacun.
  - Exports, synthèse des rapports et assistant IA dans la langue de la personne.
- Choix de la langue : nom de la langue écrit dans cette langue, sans drapeau (une langue n'est
  pas un pays) ; suggestion sur les pages d'accès selon la langue du navigateur.
- Ajouter une langue : `messages_<code>.properties` et le code dans `Languages.java` (serveur) ;
  `<code>.json` et une ligne dans `LANGUAGES` de `i18n.ts` (front).

## Décidé le 6 décembre 2026

- L'étape 21 (Messages à la Slack) est mise de côté : un confort, pas un besoin. Priorité à ce qui rend
  JAPPO utilisable en vrai.
- Phase 3 lancée : **page d'accueil publique** d'abord (puis console de la plateforme, puis paiement).
  Direction : paysage peint, lagon et baobabs (`JAPPO/inspirations/lagon-baobabs.png`), vraies captures
  du produit (`JAPPO/inspirations/captures/`, script `captures-vitrine.mjs`).
- Structure vitrine : base `jappo_vitrine` à créer par un compte MySQL root (le compte `jappo` n'en a pas
  le droit), puis lancer le back-end avec `DB_NAME=jappo_vitrine APP_DEMO_SHOWCASE=true`.

## La suite, dans l'ordre

1. Faire valider l'étape 37, et les étapes 23, 25 et 26.
2. **21 : Messages à la façon de Slack** : réponses en fil, réactions, mentions @ (dont @all,
   reconnu dans toutes les langues), barre d'actions au survol, séparateur des non-lus,
   « X écrit… », brouillons, ↑ pour modifier son dernier message. Découper `ChatService` à cette
   occasion.
3. **Accueil de l'entrepreneur**, à refaire.
4. **Stabilisation** : base de démo propre (`jappo_v2` contient des séances de test), découpage des
   gros services (`MeetingService`, `DeliverableService`, `AgentActions`, `AssistantService`,
   `TrackingService`), identifiants Gmail du `.env` (refusés : les emails ne partent pas),
   origine `http://localhost:4200` à autoriser pour la connexion Google.

Reportés : 24 (mettre à jour une cohorte depuis son programme), coach référent par projet, quota
de l'assistant selon l'abonnement. Plus tard : page d'accueil publique, console d'administration de
la plateforme, paiement, coach indépendant, rôle bailleur, réseaux de structures
(voir [feuille-de-route.md](feuille-de-route.md)).

## Façon de travailler (demandée par le porteur du projet)

- Chaque étape : on présente le plan, il le valide ; on livre, il valide le résultat.
- Réponses, interface et documents en français.
- Rien ne s'enregistre tout seul : bouton Enregistrer, et confirmation avant de quitter un brouillon.
- Interrupteurs plutôt que cases à cocher pour les réglages.
- Style Apple (HIG, coins squircle, fond groupé), sans Tailwind. Couleur signature : bleu-vert
  lagon et accent vanille.
- Aucun motif « fait par une IA » : pas de liseré coloré sur le côté, pas de dégradé, pas de fond
  teinté décoratif.
- « Inspire-toi de X » : retoucher l'élément visé, pas refaire l'écran.
- Cliquer un fichier ouvre toujours un aperçu ; format non pris en charge : le dire et proposer
  Télécharger.
- Stocker des codes, jamais des libellés (multilingue).
- Front rangé selon le guide Angular : par fonctionnalité, un composant = un dossier
  `.ts` / `.html` / `.css`.
- Ne jamais afficher les secrets du `.env`. Ne pas pousser sans demande.

## Lancer et tester

- Tout lancer : `start-jappo.cmd` dans le dossier `JAPPO` (voir `LANCER-JAPPO.md`).
- MySQL : service `MySQL84`, **port 3307** (le 3306 est un autre serveur, piège connu).
- Base de la refonte : `jappo_v2`. Lancer le back-end avec `DB_NAME=jappo_v2`.
  Emails : `MAIL_MODE=terminal` par défaut, ils s'affichent dans le terminal du back-end (liens
  compris) et rien ne part ; `MAIL_MODE=smtp` pour les envoyer vraiment.
  Ne pas modifier les données de démo sans le dire.
- Tests du back-end : `./mvnw test` (environ 96 tests). Ils vident la base `jappo_schema_gen`, qui ne
  contient que des comptes `@jappo.test`.
- Front : lancer `ng build` / `ng test` avec `CI=1 NG_CLI_ANALYTICS=false` et l'entrée standard
  fermée, sinon le processus ne rend pas la main.
- Les fichiers sont souvent en CRLF : un remplacement par script doit en tenir compte.
- Ne plus retoucher un fichier de migration Flyway une fois le serveur lancé dessus.
