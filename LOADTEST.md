# Token Caching Optimization

## Problem

The initial BFF Backend API always fetched a new token for the Rides API on every request. This resulted in delays of **350ms per API call** due to the token acquisition overhead.

## Solution

We introduced a two-level caching strategy to store tokens:

1. **Local Memory Cache** – In-process cache for fastest possible access.
2. **Redis Cache** – Distributed cache shared across instances for resilience and consistency.

Tokens are cached using an expiration key derived from the token's expiration time minus a safe threshold, ensuring tokens are refreshed before they actually expire.

## Results

We conducted a load test simulating 50 concurrent users making requests to the proteced API endpoint. The deployment of the pods was done to a resource constrained AKS cluster. The results were as follows:

### Single Pod

| Metric                   | No Cache | Redis  | Redis + Memory Cache |
| ------------------------ | -------- | ------ | -------------------- |
| Request per Second (RPS) | 100.84   | 91.5   | 142.15               |
| Response Time (ms)       | 803.5    | 705.71 | 392.08               |
| Auth Token Time (ms)     | 708      | 289    | 132                  |

### Multiple Pods (2 Replicas)

| Metric                   | No Cache | Redis  | Redis + Memory Cache |
| ------------------------ | -------- | ------ | -------------------- |
| Request per Second (RPS) | 84.49    | 126.71 | 151.32               |
| Response Time (ms)       | 649.32   | 532    | 429.31               |
| Auth Token Time (ms)     | 379.85   | 228    | 104.7                |

You can see that the caching strategy significantly reduced the latency of API calls, especially when both Redis and Memory Cache were used together. The auth token acquisition time was reduced from 708ms to 132ms with caching, and the overall response time was also improved. You can also clearly tell by the response times that there was an impact on the performance due to the configuration of the cluster. If we simulate it for a single user the results are as follows:

| Auth duration            | No Cache | Redis  | Redis + Memory Cache |
| ------------------------ | -------- | ------ | -------------------- |
| Request 1 duration (ms)  | 410      | 2008   | 2747                 |
| Request 2 duration (ms)  | 290      | 12     | 5                    |
| Request 3 duration (ms)  | 547      | 5      | 4                    |

Here you really see the impact of the caching strategy on the auth token acquisition time. The first request takes significantly longer when using Redis due to the initial initialization and authentication process, but subsequent requests are much faster due to the cached token. The memory cache provides the fastest access to tokens, resulting in the lowest auth duration for subsequent requests.

## Conclusion

The implementation of token caching using Redis and in-memory cache significantly improved the performance of the BFF backend API. The auth token acquisition time was reduced by approximately 81% to 98% with caching, and the overall response time was also improved. The results demonstrate that caching is an effective strategy for optimizing token retrieval and enhancing the user experience in applications that rely on external APIs for authentication and authorization.
