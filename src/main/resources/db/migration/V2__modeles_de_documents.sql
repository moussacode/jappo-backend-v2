-- Modèles de documents (docs/produit.md, § 6.2) : un livrable attendu de format DOCUMENT
-- pointe vers l'un d'eux. Ils sont communs à toutes les structures.
-- La définition décrit les blocs à remplir ; l'écran Document s'en sert pour l'affichage.

INSERT INTO document_template (id, code, name, description, definition, definition_version) VALUES
(UUID_TO_BIN('0193f000-0000-7000-8000-000000000001'), 'BMC', 'Business Model Canvas',
 'Les 9 blocs du modèle économique, sur une seule page.',
 JSON_OBJECT('kind', 'canvas', 'blocks', JSON_ARRAY(
   JSON_OBJECT('key', 'partners', 'title', 'Partenaires clés'),
   JSON_OBJECT('key', 'activities', 'title', 'Activités clés'),
   JSON_OBJECT('key', 'resources', 'title', 'Ressources clés'),
   JSON_OBJECT('key', 'value', 'title', 'Proposition de valeur'),
   JSON_OBJECT('key', 'relationships', 'title', 'Relations clients'),
   JSON_OBJECT('key', 'channels', 'title', 'Canaux'),
   JSON_OBJECT('key', 'segments', 'title', 'Segments de clientèle'),
   JSON_OBJECT('key', 'costs', 'title', 'Structure de coûts'),
   JSON_OBJECT('key', 'revenues', 'title', 'Sources de revenus'))), 1),
(UUID_TO_BIN('0193f000-0000-7000-8000-000000000002'), 'BUSINESS_PLAN', 'Business plan',
 'Le plan complet : marché, offre, organisation, finances.',
 JSON_OBJECT('kind', 'sections', 'blocks', JSON_ARRAY(
   JSON_OBJECT('key', 'summary', 'title', 'Résumé'),
   JSON_OBJECT('key', 'problem', 'title', 'Problème et solution'),
   JSON_OBJECT('key', 'market', 'title', 'Marché et concurrence'),
   JSON_OBJECT('key', 'offer', 'title', 'Offre et modèle économique'),
   JSON_OBJECT('key', 'marketing', 'title', 'Stratégie commerciale'),
   JSON_OBJECT('key', 'team', 'title', 'Équipe et organisation'),
   JSON_OBJECT('key', 'finance', 'title', 'Prévisions financières'),
   JSON_OBJECT('key', 'funding', 'title', 'Besoins de financement'))), 1),
(UUID_TO_BIN('0193f000-0000-7000-8000-000000000003'), 'PITCH_DECK', 'Pitch deck',
 'Une présentation courte pour un jury ou des investisseurs.',
 JSON_OBJECT('kind', 'slides', 'blocks', JSON_ARRAY(
   JSON_OBJECT('key', 'title', 'title', 'Titre et accroche'),
   JSON_OBJECT('key', 'problem', 'title', 'Problème'),
   JSON_OBJECT('key', 'solution', 'title', 'Solution'),
   JSON_OBJECT('key', 'market', 'title', 'Marché'),
   JSON_OBJECT('key', 'traction', 'title', 'Traction'),
   JSON_OBJECT('key', 'business', 'title', 'Modèle économique'),
   JSON_OBJECT('key', 'team', 'title', 'Équipe'),
   JSON_OBJECT('key', 'ask', 'title', 'Demande'))), 1);
