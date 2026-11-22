# Monitoreo en Kubernetes

```bash
helm repo add prometheus-community https://prometheus-community.github.io/helm-charts
helm install monitoreo prometheus-community/kube-prometheus-stack -n monitoring --create-namespace
kubectl apply -f k8s/monitoreo/
kubectl -n monitoring port-forward svc/monitoreo-grafana 3000:80
```

Luego importar en Grafana el tablero `monitoreo/grafana/dashboards/panaderia.json`
(las consultas usan `job="app"`; el `ServiceMonitor` de esta carpeta asigna ese nombre).
En GKE tambien se puede usar **Google Cloud Managed Service for Prometheus** con el mismo `PodMonitoring`.
