package sn.jappo.shared.web;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import sn.jappo.shared.error.ApiException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Format unique des listes paginées : { items, page: { number, size, totalElements, totalPages } }. */
public record PageResponse<T>(List<T> items, PageInfo page) {

    public record PageInfo(int number, int size, long totalElements, int totalPages) {
    }

    public static final int DEFAULT_SIZE = 50;
    public static final int MAX_SIZE = 100;

    /** Découpe une liste déjà triée et filtrée en mémoire (annuaire public, quelques centaines d'éléments). */
    public static <E, T> PageResponse<T> slice(List<E> all, Integer page, Integer size, int defaultSize, Function<E, T> mapper) {
        int number = page == null ? 0 : page;
        int pageSize = size == null ? defaultSize : size;
        if (number < 0 || pageSize < 1 || pageSize > MAX_SIZE) {
            throw ApiException.invalid("size", "PAGE_RANGE", "error.page.range", "max", MAX_SIZE);
        }
        int from = (int) Math.min((long) number * pageSize, all.size());
        int to = Math.min(from + pageSize, all.size());
        int pages = (all.size() + pageSize - 1) / pageSize;
        return new PageResponse<>(all.subList(from, to).stream().map(mapper).toList(), new PageInfo(number, pageSize, all.size(), pages));
    }

    public static <E, T> PageResponse<T> of(Page<E> page, Function<E, T> mapper) {
        return new PageResponse<>(page.getContent().stream().map(mapper).toList(),
                new PageInfo(page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages()));
    }

    /**
     * Construit la pagination à partir des paramètres page, size, sort, en n'acceptant que les
     * tris déclarés (nom public → propriété de l'entité). Un tri inconnu donne 400.
     */
    public static Pageable pageable(Integer page, Integer size, List<String> sort, Map<String, String> allowedSorts,
                                    Sort defaultSort) {
        int number = page == null ? 0 : page;
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (number < 0 || pageSize < 1 || pageSize > MAX_SIZE) {
            throw ApiException.invalid("size", "PAGE_RANGE", "error.page.range", "max", MAX_SIZE);
        }
        if (sort == null || sort.isEmpty()) return PageRequest.of(number, pageSize, defaultSort);
        List<Sort.Order> orders = new ArrayList<>();
        // Spring découpe un seul `sort=name,desc` en deux valeurs : un sens (asc, desc) s'applique au champ qui le précède.
        for (String spec : sort) {
            for (String part : spec.split(",")) {
                String token = part.trim();
                if (token.isEmpty()) continue;
                boolean direction = token.equalsIgnoreCase("asc") || token.equalsIgnoreCase("desc");
                String property = direction ? null : allowedSorts.get(token);
                if (direction && !orders.isEmpty()) {
                    Sort.Order last = orders.removeLast();
                    orders.add(token.equalsIgnoreCase("desc") ? last.with(Sort.Direction.DESC) : last.with(Sort.Direction.ASC));
                    continue;
                }
                if (property == null) throw new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST",
                        "error.sortUnavailable", "sort", token);
                orders.add(Sort.Order.asc(property));
            }
        }
        return PageRequest.of(number, pageSize, Sort.by(orders));
    }
}
