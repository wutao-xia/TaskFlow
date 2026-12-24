package com.taskflow.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 状态机：规则全部来自 status_transition 表，代码里不硬编码任何流转关系。
 * 加状态 / 改约束只需要改数据，不需要改这里。
 * from_status = "*" 的规则对所有状态生效（例如“挂起 / 取消”这类通用动作），
 * 同一动作在具体状态上有规则时，具体规则优先于通配规则。
 */
public final class StateMachine {

    /** 通配源状态：对任意当前状态生效。 */
    public static final String WILDCARD = "*";

    private final Map<String, List<Model.Transition>> byFrom = new LinkedHashMap<>();
    private final List<Model.Transition> wildcard = new ArrayList<>();

    public StateMachine(List<Model.Transition> rows) {
        for (Model.Transition t : rows) {
            if (WILDCARD.equals(t.from())) {
                wildcard.add(t);
            } else {
                byFrom.computeIfAbsent(t.from(), k -> new ArrayList<>()).add(t);
            }
        }
    }

    /** 某状态下可用的动作：该状态的精确规则 + 通配规则，按动作编码去重（精确优先）。 */
    public List<Model.Transition> actionsOf(String from) {
        Map<String, Model.Transition> merged = new LinkedHashMap<>();
        for (Model.Transition t : byFrom.getOrDefault(from, List.of())) {
            merged.put(t.action(), t);
        }
        for (Model.Transition t : wildcard) {
            merged.putIfAbsent(t.action(), t);
        }
        return new ArrayList<>(merged.values());
    }

    /** 按动作名解析流转，非法时抛 DomainException。所有状态变更必须经过这里。 */
    public Model.Transition resolve(String from, String action) {
        Model.Transition t = find(byFrom.get(from), action);
        if (t == null) {
            t = find(wildcard, action);
        }
        if (t == null) {
            throw new DomainException("非法状态流转：" + Statuses.label(from) + " 不支持动作 " + action);
        }
        return t;
    }

    /** 按目标状态反查动作（拖拽/点击某列时使用）。没有合法路径返回 null。 */
    public Model.Transition resolveTo(String from, String to) {
        Model.Transition t = findTo(byFrom.get(from), to);
        if (t == null) {
            t = findTo(wildcard, to);
        }
        return t;
    }

    private static Model.Transition find(List<Model.Transition> rows, String action) {
        if (rows == null) {
            return null;
        }
        for (Model.Transition t : rows) {
            if (t.action().equals(action)) {
                return t;
            }
        }
        return null;
    }

    private static Model.Transition findTo(List<Model.Transition> rows, String to) {
        if (rows == null) {
            return null;
        }
        for (Model.Transition t : rows) {
            if (t.to().equals(to)) {
                return t;
            }
        }
        return null;
    }

    public int size() {
        int n = wildcard.size();
        for (List<Model.Transition> v : byFrom.values()) {
            n += v.size();
        }
        return n;
    }
}
