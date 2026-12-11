package org.jahia.modules.formidable.engine.logic;

/**
 * How the rules of one element combine: ALL shows it when every rule holds, ANY when one
 * rule holds. Stored in the {@code logicsMatch} property; absent or unknown reads as ALL,
 * the stricter of the two.
 */
public enum LogicMatch {
    ALL,
    ANY;

    public static LogicMatch fromStored(String stored) {
        return "any".equals(stored) ? ANY : ALL;
    }
}
