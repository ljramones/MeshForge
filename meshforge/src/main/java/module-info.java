module org.dynamisengine.meshforge {
    requires org.dynamisengine.vectrix;
    requires org.dynamisengine.vectrix.render;
    requires jdk.incubator.vector;
    requires java.logging;

    exports org.dynamisengine.meshforge.api;
    exports org.dynamisengine.meshforge.core.attr;
    exports org.dynamisengine.meshforge.core.bounds;
    exports org.dynamisengine.meshforge.core.builder;
    exports org.dynamisengine.meshforge.core.mesh;
    exports org.dynamisengine.meshforge.core.topology;
    exports org.dynamisengine.meshforge.ops.cluster;
    exports org.dynamisengine.meshforge.ops.generate;
    exports org.dynamisengine.meshforge.ops.lod;
    exports org.dynamisengine.meshforge.ops.modify;
    exports org.dynamisengine.meshforge.ops.optimize;
    exports org.dynamisengine.meshforge.ops.pipeline;
    exports org.dynamisengine.meshforge.ops.simplify;
    exports org.dynamisengine.meshforge.ops.weld;
    exports org.dynamisengine.meshforge.pack.buffer;
    exports org.dynamisengine.meshforge.pack.layout;
    exports org.dynamisengine.meshforge.pack.packer;
    exports org.dynamisengine.meshforge.pack.spec;
}
