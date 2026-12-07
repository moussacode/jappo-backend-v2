package sn.jappo.shared.security;

/**
 * Rôle d'une personne sur toute la plateforme, indépendamment des structures. SUPPORT : l'équipe qui
 * répond aux demandes et consulte les comptes ; SUPER_ADMIN : tout, dont suspendre et gérer l'équipe.
 */
public enum PlatformRole { USER, SUPPORT, SUPER_ADMIN }
