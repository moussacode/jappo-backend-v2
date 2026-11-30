# Feuille de route de la refonte

Ordre décidé le 26 novembre 2026. Chaque étape suit le même cycle : plan, validation, réalisation,
tests, résultat montré.

## Fait

Étapes 1 à 9 : audit, produit, modèle de données, API, design system, authentification et
structure, programmes, cohortes (navigation en onglets), enregistrement explicite, livrables.

## Phase 1 : indispensable (V0)

1. ✓ **Notifications** (étape 10) : cloche dans l'application, en temps réel, et emails (livrable rendu,
   correction demandée, validé, nouveau message, invitation), avec des préférences par personne.
2. ✓ **Le projet de l'entrepreneur** (étape 11) : modifier le nom, la description, le secteur et le logo,
   gérer les co-porteurs.
3. ✓ **Accueil réel** (admin, coach, étape 12) : livrables à relire, retards et blocages de tous ses
   programmes, prochaines séances, premiers pas.
4. ✓ **Écran Projets** (étape 13) : tous les projets, vues (en cours, en retard, bloqués, terminés,
   arrêtés), recherche, filtres programme et cohorte, tri, colonnes au choix, export CSV.
5. ✓ **Recherche globale** (Ctrl+K, étape 14) sur les vraies données : programmes, cohortes,
   projets, membres, activités et actions, dans le périmètre de chaque rôle.

La mise en ligne attend.

## Phase 2 : bien accompagner

6. ✓ **Séances et réunions sur la plateforme** (étape 15) : planifier (Accueil, cohorte, projet,
   activité de type séance), rejoindre en visio (LiveKit, onglet à part), présence, compte rendu.
7. ✓ **Ressources** (étape 16) : bibliothèque de fichiers et de liens, jointe aux activités du
   programme (copiée au lancement) ou d'une cohorte ; l'entrepreneur voit celles de ses activités.
8. **Activités propres à une cohorte ou à un seul projet** (étape 23).
9. **Mettre à jour une cohorte en cours depuis son programme** (étape 24) : voir les différences et choisir
   ce qu'on applique, sans jamais toucher au travail déjà rendu ou validé.
10. **Réglages de la structure** (étape 25) : seuil de blocage, délai de retour.
11. ✓ **Exports et rapports pour les bailleurs** (étape 22) : onglet Rapport du programme, pour tout
    le programme ou une cohorte (chiffres clés, issues, projets, séances tenues et présence, étapes),
    export Excel (Synthèse, Projets, Séances, Étapes) et CSV.
12. **Finitions des livrables** (étape 26) : aperçu des PDF et des images, purge des fichiers jamais joints,
    protection contre le double envoi.

Fait aussi pendant la phase 2, à la demande : Mon parcours en carte (17), ressources de
l'entrepreneur (18), messagerie à la Slack (19), séances ouvertes à toute la cohorte avec discussion
dans la salle (20), séances comme Google Meet : démarrer maintenant, lien de séance, personnes
extérieures, terminer pour tous (20b).

Ensuite : Messages avec l'UX de Slack (21), accueil de l'entrepreneur, stabilisation.

Reporté sans échéance : l'ordre des onglets de cohortes partagé par toute l'équipe.

## Phase 3 : vendre

13. **Page d'accueil publique** (vitrine), reprise de l'ancienne version.
14. **Console d'administration de la plateforme** (refaite).
15. **Assistant IA pédagogique** : un assistant qui s'appuie sur les ressources et le contexte de
    l'entrepreneur (approche RAG) pour l'aider à **comprendre** les notions et à progresser. Il
    ne fait jamais l'activité ou le livrable à sa place.
16. **Abonnements et paiements** (Wave, Orange Money, carte), limites par formule.

## Phase 4 : évolutions après la V0

17. **Coach indépendant** : un coach sans structure a son propre espace, crée ses programmes et
    les propose.
18. **Rôle bailleur** : accès en lecture aux programmes et cohortes qu'il finance, avec les
    rapports et les exports.
19. **Réseaux de structures** : une structure (par exemple un fonds comme le 3FPT) finance et
    suit plusieurs structures (écoles, incubateurs), avec des vues consolidées.

Le modèle actuel (une structure = un espace isolé) le permet : on ajoutera un lien entre
structures et des droits de lecture, sans tout refaire.

## En continu

Version téléphone, accessibilité, performance, tests automatiques (CI), fusion et publication des
branches, base de démo propre. Question ouverte : reprendre les données de l'ancienne version ?
