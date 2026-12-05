package sn.jappo.shared.web;

import java.util.List;

/** Format unique des listes non paginées : { items: [...] } (docs/api.md). */
public record Items<T>(List<T> items) {

    public Items {
        items = List.copyOf(items);
    }
}
