package sn.jappo.program.domain;

/** Élément ordonné d'une liste (étapes d'un programme, activités d'une étape). */
public interface Positioned {

    int getPosition();

    void setPosition(int position);
}
