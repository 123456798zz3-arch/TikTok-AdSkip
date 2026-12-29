package com.bytedance.i18n.region.network.model;
import java.util.*;
public class SimInfoModel { public final String simOp, netOp, simOpName, netOpName; public final boolean roaming; public final List types; public SimInfoModel(String simOp, String netOp, String simOpName, String netOpName, boolean roaming, List types){this.simOp=simOp;this.netOp=netOp;this.simOpName=simOpName;this.netOpName=netOpName;this.roaming=roaming;this.types=types;} }
