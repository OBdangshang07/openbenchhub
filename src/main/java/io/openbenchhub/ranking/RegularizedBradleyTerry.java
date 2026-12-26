package io.openbenchhub.ranking;

import java.util.*;

/** MAP Bradley–Terry with a fixed N(0,1) prior on each model's log strength.
 * Observations are already averaged per account/model-pair by the caller.
 * No fictitious pairwise wins are added. See docs/PREFERENCE_RANKING_V2.md.
 */
final class RegularizedBradleyTerry {
    private RegularizedBradleyTerry() {}
    static final double PRIOR_PRECISION = 1.0;
    private static final double TOLERANCE = 1e-9;
    private record Edge(int other, double wins, double total) {}

    static Map<String,Double> scores(Map<String,Map<String,Double>> wins) {
        var keys=new ArrayList<>(new TreeSet<>(wins.keySet()));
        int size=keys.size();
        var index=new HashMap<String,Integer>();
        for(int i=0;i<size;i++) index.put(keys.get(i),i);
        var edges=new ArrayList<List<Edge>>();
        double[] lower=new double[size],upper=new double[size],theta=new double[size];
        for(int i=0;i<size;i++) {
            var list=new ArrayList<Edge>();
            for(var edge:new TreeMap<>(wins.get(keys.get(i))).entrySet()) {
                double w=edge.getValue(),l=wins.get(edge.getKey()).get(keys.get(i));
                if(!Double.isFinite(w) || !Double.isFinite(l) || w<0 || l<0 || w+l<=0)
                    throw new IllegalArgumentException("Invalid preference weights");
                list.add(new Edge(index.get(edge.getKey()),w,w+l));
                lower[i]-=l/PRIOR_PRECISION; upper[i]+=w/PRIOR_PRECISION;
            }
            edges.add(list);
        }
        // Exact coordinate minimization of a strictly convex penalized likelihood.
        // A safeguarded Newton step stays inside the known derivative-root bracket.
        boolean converged=size==0;
        for(int sweep=0;sweep<10000 && !converged;sweep++) {
            for(int i=0;i<size;i++) {
                double lo=lower[i],hi=upper[i],value=theta[i];
                for(int iteration=0;iteration<80;iteration++) {
                    double gradient=PRIOR_PRECISION*value,curvature=PRIOR_PRECISION;
                    for(var e:edges.get(i)) {
                        double p=sigmoid(value-theta[e.other]);
                        gradient+=e.total*p-e.wins;
                        curvature+=e.total*p*(1-p);
                    }
                    if(Math.abs(gradient)<TOLERANCE/10) break;
                    if(gradient>0) hi=value; else lo=value;
                    double next=value-gradient/curvature;
                    if(next<=lo || next>=hi) next=lo+(hi-lo)/2;
                    if(next==value) break;
                    value=next;
                }
                theta[i]=value;
            }
            // Pair differences are shift-invariant; centering minimizes the fixed prior.
            double mean=Arrays.stream(theta).average().orElse(0);
            for(int i=0;i<size;i++) theta[i]-=mean;
            double residual=0;
            for(int i=0;i<size;i++) {
                double gradient=PRIOR_PRECISION*theta[i];
                for(var e:edges.get(i)) gradient+=e.total*sigmoid(theta[i]-theta[e.other])-e.wins;
                residual=Math.max(residual,Math.abs(gradient));
            }
            converged=residual<TOLERANCE;
        }
        if(!converged) throw new IllegalStateException("Preference strength fit did not converge");
        var result=new LinkedHashMap<String,Double>();
        for(int i=0;i<size;i++) result.put(keys.get(i),100*sigmoid(theta[i]));
        return result;
    }

    private static double sigmoid(double value) {
        if(value>=0) return 1/(1+Math.exp(-value));
        double exp=Math.exp(value); return exp/(1+exp);
    }
}
