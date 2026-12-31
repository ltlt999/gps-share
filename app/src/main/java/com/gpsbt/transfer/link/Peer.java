package com.gpsbt.transfer.link;

public final class Peer {

    public final String name;

    public final String address;

    public final long connectedAt;

    public Peer(String name, String address, long connectedAt) {
        this.name = name == null ? "" : name;
        this.address = address == null ? "" : address;
        this.connectedAt = connectedAt;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof Peer)) {
            return false;
        }
        return address.equals(((Peer) other).address);
    }

    @Override
    public int hashCode() {
        return address.hashCode();
    }

    @Override
    public String toString() {
        return name.isEmpty() ? address : name + "(" + address + ")";
    }
}
