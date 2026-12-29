package com.crtracker.standalone;

public final class TestMain {
    public static void main(String[] args) {
        TestSupport t = new TestSupport();
        t.run("Crypto.poly1305", () -> CryptoTest.poly1305(t));
        t.run("Crypto.secretbox", () -> CryptoTest.secretbox(t));
        t.run("Crypto.rc4", () -> CryptoTest.rc4(t));
        t.run("Crypto.hex", () -> CryptoTest.hex(t));
        t.run("PcapStream", () -> PcapStreamTest.run(t));
        t.run("TcpFrameReassembler", () -> TcpFrameReassemblerTest.run(t));
        t.run("HpLabelSnapshot (HP label regression)", () -> HpLabelSnapshotTest.run(t));
        t.run("HpLabelLayout (overlap avoidance)", () -> HpLabelLayoutTest.run(t));
        t.run("ElixirModel", () -> ElixirModelTest.run(t));
        t.run("ResolutionScale", () -> ResolutionScaleTest.run(t));
        t.run("DistributionAssets (self-sufficiency)", () -> DistributionAssetsTest.run(t));
        t.run("GameVersionSupport (Hero Zappies / Evo Sparky)", () -> GameVersionSupportTest.run(t));
        System.exit(t.finish());
    }
}
