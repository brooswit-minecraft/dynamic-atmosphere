package io.github.brooswitminecraft.dynamicatmosphere;
/** Continuous material capacity curve; the physical amount and storage units are unchanged. */
public record ThermalCapacity(double cold,double reference,double hot,double exponent) {
 private static final double LOG_64 = Math.log(64);
 private double shaped(double s){if(exponent==4){double q=s*s;return q*q;}return Math.pow(s,exponent);}
 public static final ThermalCapacity DEFAULT = new ThermalCapacity(-2,.5,4,4);
 public ThermalCapacity {if(!Double.isFinite(cold)||!Double.isFinite(reference)||!Double.isFinite(hot)||!Double.isFinite(exponent)||!(cold<reference&&reference<hot)||exponent<2||exponent>8)throw new IllegalArgumentException("invalid thermal curve");}
 public double factor(double t){if(!Double.isFinite(t))return Double.NaN;if(t<=cold)return 2;if(t>=hot)return 1.0/64;if(t<=reference){double s=(reference-t)/(reference-cold);return 1+shaped(s);}double s=(t-reference)/(hot-reference);return Math.exp(-LOG_64*shaped(s));}
 public int apply(int base,double t){if(base<0)return -1;if(base==0)return 0;if(!Double.isFinite(t))return -1;if(base>AtmosphereGrid.MAX_AMOUNT)throw new IllegalArgumentException("physical capacity exceeds base");return Math.max(1,(int)Math.round(base*factor(t)));}
}
