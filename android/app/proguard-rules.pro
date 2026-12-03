# ML Kit instantiates the ComponentRegistrar classes named in its manifest by reflection; R8 full mode drops their
# no-arg constructors and translation never initializes.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
