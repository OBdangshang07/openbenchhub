package io.openbenchhub.ranking;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class RegularizedBradleyTerryTest {
    private static final class Graph {
        final Map<String,Map<String,Double>> wins=new TreeMap<>();
        Graph pair(String a,String b,double aw,double bw) {
            wins.computeIfAbsent(a,k->new TreeMap<>()).put(b,aw);
            wins.computeIfAbsent(b,k->new TreeMap<>()).put(a,bw);return this;
        }
        Map<String,Double> fit() {return RegularizedBradleyTerry.scores(wins);}
    }
    private double logit(double score) {return Math.log(score/(100-score));}

    @Test void singleUnanimousComparisonIsFiniteAndConservativeButMorePeopleAddEvidence() {
        var one=new Graph().pair("A","B",1,0).fit();
        var many=new Graph().pair("A","B",100,0).fit();
        assertThat(one.get("A")).isBetween(50.0,60.0);
        assertThat(one.get("A")+one.get("B")).isCloseTo(100,within(1e-7));
        assertThat(many.get("A")).isBetween(one.get("A"),100.0);
        // For the two-model optimum theta + sigmoid(2*theta) - 1 = 0.
        double theta=logit(one.get("A"));
        assertThat(theta+1/(1+Math.exp(-2*theta))-1).isCloseTo(0,within(1e-8));
    }

    @Test void balancedCycleHasNoSpuriousOrderAndInputOrderDoesNotMatter() {
        var graph=new Graph().pair("A","B",7,0).pair("B","C",7,0).pair("C","A",7,0);
        assertThat(graph.fit().values()).allSatisfy(s->assertThat(s).isCloseTo(50,within(1e-7)));
        var reversed=new Graph().pair("C","A",7,0).pair("B","C",7,0).pair("A","B",7,0);
        assertThat(reversed.fit()).isEqualTo(graph.fit());
    }

    @Test void everyAdditionalUnanimousOpponentDoesNotAddAnotherVirtualLoss() {
        var graph=new Graph().pair("Winner","Opponent0",1,0);
        double previous=graph.fit().get("Winner");
        for(int i=1;i<8;i++) {
            graph.pair("Winner","Opponent"+i,1,0);
            double score=graph.fit().get("Winner");
            assertThat(score).isGreaterThan(previous);previous=score;
        }
    }

    @Test void opponentStrengthStillMattersAndSwappingAllOutcomesMirrorsScores() {
        var graph=new Graph().pair("A","Strong",2,0).pair("B","Weak",2,0)
            .pair("Strong","Middle",8,0).pair("Middle","Weak",8,0);
        var scores=graph.fit();assertThat(scores.get("A")).isGreaterThan(scores.get("B"));
        var reverse=new Graph();
        for(var a:graph.wins.entrySet()) for(var b:a.getValue().entrySet())
            if(a.getKey().compareTo(b.getKey())<0) reverse.pair(a.getKey(),b.getKey(),graph.wins.get(b.getKey()).get(a.getKey()),b.getValue());
        var mirrored=reverse.fit();
        for(String key:scores.keySet()) assertThat(mirrored.get(key)).isCloseTo(100-scores.get(key),within(1e-6));
    }

    @Test void sparseLargeEvidenceFitSatisfiesThePenalizedLikelihoodStationarity() {
        var graph=new Graph();
        for(int i=0;i<30;i++) graph.pair("Node"+i,"Node"+(i+1),i%3==0?1000:3,i%2==0?0:2);
        var scores=graph.fit();
        for(var row:graph.wins.entrySet()) {
            double theta=logit(scores.get(row.getKey())),gradient=theta;
            for(var edge:row.getValue().entrySet()) {
                double total=edge.getValue()+graph.wins.get(edge.getKey()).get(row.getKey());
                gradient+=total/(1+Math.exp(logit(scores.get(edge.getKey()))-theta))-edge.getValue();
            }
            assertThat(gradient).isCloseTo(0,within(1e-7));
        }
    }
}
