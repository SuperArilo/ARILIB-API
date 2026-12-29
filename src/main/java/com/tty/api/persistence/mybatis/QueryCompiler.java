package com.tty.api.persistence.mybatis;

import com.tty.api.persistence.model.EntityModel;
import com.tty.api.persistence.model.BeanAccess;
import com.tty.api.persistence.query.Query;
import com.tty.api.enumType.SQLType;

import java.util.*;

final class QueryCompiler<T> {

    record Sql(String expression, List<Object> parameters) {}

    private final Map<String, String> columns;
    private final EntityModel<T, ?> model;
    private final SQLType sqlType;

    QueryCompiler(EntityModel<T, ?> model, Map<String, String> columns, SQLType sqlType) {
        this.model = model;
        this.columns = columns;
        this.sqlType = sqlType;
    }

    String column(String property) {
        String name = this.columns.get(property);
        if (name == null) throw new IllegalArgumentException("Unmapped property: " + property);
        return SqlSyntax.column(this.sqlType, name);
    }

    String orderColumn(String property) {
        String column = column(property);
        return this.model.propertyType(property) == String.class ? SqlSyntax.exactString(this.sqlType, column) : column;
    }

    Sql compile(Query<T> query) {
        if (query.entityType() != this.model.entityType())
            throw new IllegalArgumentException("Query entity mismatch");

        var parameters = new ArrayList<>();
        return new Sql(condition(query.condition(), parameters), List.copyOf(parameters));
    }

    Sql rankSql(Query<T> query, T entity) {
        if (query.entityType() != this.model.entityType())
            throw new IllegalArgumentException("Query entity mismatch");
        var parameters = new ArrayList<>();
        String conditionSql = condition(query.condition(), parameters);
        String beforeSql = sortsBefore(query.orders(), entity, parameters);
        return new Sql("(" + conditionSql + ") AND (" + beforeSql + ")", List.copyOf(parameters));
    }

    private String sortsBefore(List<Query.Order> orders, T entity, List<Object> parameters) {
        var effective = new ArrayList<>(orders);
        boolean hasId = false;
        for (Query.Order order : orders)
            if (order.property().equals(this.model.idProperty())) hasId = true;
        if (!hasId) effective.add(new Query.Order(this.model.idProperty(), true));

        var disjuncts = new ArrayList<String>();
        var equalities = new ArrayList<String>();
        for (int i = 0; i < effective.size(); i++) {
            Query.Order order = effective.get(i);
            String column = orderColumn(order.property());
            Object value = BeanAccess.read(entity, order.property());
            String valueParameter = "{" + parameters.size() + "}";
            parameters.add(value);
            String comparison = order.ascending() ? " < " : " > ";
            String prefix = equalities.isEmpty() ? "" : String.join(" AND ", equalities) + " AND ";
            disjuncts.add("(" + prefix + column + comparison + valueParameter + ")");
            if (i < effective.size() - 1) {
                String equalityParameter = "{" + parameters.size() + "}";
                parameters.add(value);
                equalities.add(column + " = " + equalityParameter);
            }
        }
        return "(" + String.join(" OR ", disjuncts) + ")";
    }

    private String condition(Query.Condition condition, List<Object> parameters) {
        if (condition instanceof Query.Group(boolean and, Set<Query.Condition> children)) {
            if (children.isEmpty()) return and ? "1 = 1" : "1 = 0";
            var expressions = new ArrayList<String>();
            for (var child : children) expressions.add(condition(child, parameters));
            return "(" + String.join(and ? " AND " : " OR ", expressions) + ")";
        }
        var atom = (Query.Atom) condition;
        String column = column(atom.property());
        if (atom.operator() == Query.Operator.IS_NULL) return column + " IS NULL";
        if (atom.operator() == Query.Operator.IS_NOT_NULL) return column + " IS NOT NULL";
        String rangeOp = switch (atom.operator()) {
            case GT -> " > ";
            case LT -> " < ";
            case GE -> " >= ";
            case LE -> " <= ";
            default -> null;
        };
        if (rangeOp != null) {
            String parameter = "{" + parameters.size() + "}";
            parameters.add(atom.values().getFirst());
            return column + rangeOp + parameter;
        }
        if (atom.operator() == Query.Operator.IN && atom.values().isEmpty()) return "1 = 0";
        boolean string = this.model.propertyType(atom.property()) == String.class;
        if (atom.operator() == Query.Operator.IN) {
            var nativeParameters = new ArrayList<String>();
            var exactParameters = new ArrayList<String>();
            for (Object value : atom.values()) {
                String parameter = "{" + parameters.size() + "}";
                parameters.add(value);
                nativeParameters.add(parameter);
                exactParameters.add(
                        string && this.sqlType == SQLType.MYSQL
                                ? SqlSyntax.exactString(this.sqlType, parameter)
                                : parameter);
            }
            String left = string ? SqlSyntax.exactString(this.sqlType, column) : column;
            String exact = left + " IN (" + String.join(", ", exactParameters) + ")";

            return string ? "(" + column + " IN (" + String.join(", ", nativeParameters) + ") AND " + exact + ")" : exact;
        }
        var parts = new ArrayList<String>();
        for (Object value : atom.values()) {
            String parameter = "{" + parameters.size() + "}";
            parameters.add(value);
            String left = string ? SqlSyntax.exactString(this.sqlType, column) : column;
            String right = string && this.sqlType == SQLType.MYSQL ? SqlSyntax.exactString(this.sqlType, parameter) : parameter;
            String comparison = left + (atom.operator() == Query.Operator.NE ? " <> " : " = ") + right;

            if (string && atom.operator() != Query.Operator.NE)
                comparison = "(" + column + " = " + parameter + " AND " + comparison + ")";

            parts.add(comparison);
        }
        return "(" + String.join(" OR ", parts) + ")";
    }

}
