package sn.jappo.cohort.domain;

/**
 * Statut d'un livrable (docs/produit.md, § 6.7) : À rendre, Rendu, À corriger, Validé.
 * Vocabulaire partagé : le module Livrables le stocke, la progression le lit.
 */
public enum DeliverableStatus { TO_SUBMIT, SUBMITTED, CHANGES_REQUESTED, APPROVED }
