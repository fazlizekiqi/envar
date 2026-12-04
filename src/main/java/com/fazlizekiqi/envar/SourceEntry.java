package com.fazlizekiqi.envar;

/** A named reference to a config file. Public fields so it can be persisted by the IDE's XML serializer. */
public class SourceEntry {
    public String name = "";
    public String path = "";

    public SourceEntry() {
    }

    public SourceEntry(String name, String path) {
        this.name = name;
        this.path = path;
    }

    @Override
    public String toString() {
        return name;
    }
}
